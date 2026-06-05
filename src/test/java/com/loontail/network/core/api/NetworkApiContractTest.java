package com.loontail.network.core.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.model.NetworkStatus;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Characterization pin for the {@link NetworkApiClient} REST trust boundary, driven against a
 * loopback {@link HttpServer} on {@code 127.0.0.1:0} (the {@code SignalingHandshakeAuthTest}
 * pattern), fully offline. Pins, before the W4 hardening:
 *
 * <ul>
 *   <li>a 2xx body decodes into the declared DTO;</li>
 *   <li>the bearer token rides the {@code Authorization} header ONLY — never the request URI or
 *       body (a leak that broke signaling/relay-join once);</li>
 *   <li>a non-2xx error body maps to {@link ApiException} carrying the service message + status;</li>
 *   <li>TODAY's behavior for an empty / 204 body: a non-{@code Void} call yields a {@code null}
 *       DTO (NOT an {@link ApiException}). This is intentionally characterized so the W4 fix
 *       (empty body &rarr; {@code ApiException}) is attributable to that change.</li>
 * </ul>
 */
@Tag("integration")
class NetworkApiContractTest {

    private static final String TOKEN = "contract-test-token-xyz789";

    private HttpServer server;
    private final AtomicReference<Recorded> recorded = new AtomicReference<>();

    /** What the server saw on the wire for the single request under test. */
    private record Recorded(String authHeader, URI requestUri, String body) {
    }

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private NetworkApi client() {
        return new NetworkApiClient(baseUrl(), () -> TOKEN, HttpClient.newHttpClient());
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Install a handler that records the request and replies with the given status + body. */
    private void respond(String path, int status, String body) {
        server.createContext(path, recordingHandler(status, body));
    }

    private HttpHandler recordingHandler(int status, String body) {
        return exchange -> {
            recorded.set(captureRequest(exchange));
            byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            if (payload.length == 0) {
                exchange.sendResponseHeaders(status, -1);
            } else {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, payload.length);
                exchange.getResponseBody().write(payload);
            }
            exchange.close();
        };
    }

    private static Recorded captureRequest(HttpExchange exchange) throws IOException {
        String auth = exchange.getRequestHeaders().getFirst("Authorization");
        URI uri = exchange.getRequestURI();
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return new Recorded(auth, uri, body);
    }

    @Test
    void decodesA2xxBodyIntoTheDeclaredDto() throws Exception {
        respond("/presence/heartbeat", 200, "{\"status\":\"online\"}");

        Dtos.StatusResponse response = client().heartbeat().get(5, TimeUnit.SECONDS);

        assertEquals("online", response.status(), "2xx body decodes into the StatusResponse DTO");
    }

    @Test
    void bearerTokenRidesTheAuthorizationHeaderOnly() throws Exception {
        respond("/presence/status", 200, "{\"status\":\"in_world\"}");

        client().setStatus(NetworkStatus.IN_WORLD, UUID.randomUUID()).get(5, TimeUnit.SECONDS);

        Recorded request = recorded.get();
        assertEquals("Bearer " + TOKEN, request.authHeader(),
                "token travels in the Authorization header");
        assertNull(request.requestUri().getRawQuery(),
                "token must NOT be in the URL query (no ?token= leak)");
        assertFalse(request.requestUri().toString().contains(TOKEN),
                "token must NOT appear anywhere in the request URI");
        assertFalse(request.body().contains(TOKEN),
                "token must NOT appear in the request body");
    }

    @Test
    void errorBodyMapsToApiExceptionWithServiceMessageAndStatus() {
        respond("/presence/heartbeat", 403,
                "{\"error\":{\"message\":\"forbidden by policy\"}}");

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> client().heartbeat().get(5, TimeUnit.SECONDS));

        ApiException api = assertInstanceOf(ApiException.class, thrown.getCause(),
                "a non-2xx response completes exceptionally with ApiException");
        assertEquals("forbidden by policy", api.getMessage(),
                "the service error.message is surfaced");
        assertFalse(api.isServiceUnavailable(),
                "403 is not flagged as service-unavailable (that is reserved for 503)");
    }

    @Test
    void serviceUnavailableStatusIsFlagged() {
        respond("/presence/heartbeat", 503,
                "{\"error\":{\"message\":\"down for maintenance\"}}");

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> client().heartbeat().get(5, TimeUnit.SECONDS));

        ApiException api = assertInstanceOf(ApiException.class, thrown.getCause());
        assertTrue(api.isServiceUnavailable(), "a 503 status flags isServiceUnavailable()");
    }

    /**
     * W4-T05 hardening: a 2xx with an empty body (here a 204) on a non-{@code Void} call now
     * completes exceptionally with {@code ApiException(status, "empty response from service")}
     * instead of handing callers a {@code null} DTO they would NPE on. (Was a null-DTO
     * characterization in W3-T05; flipped here so the change is attributable.)
     */
    @Test
    void emptyResponseBodyRaisesApiException() {
        respond("/presence/heartbeat", 204, null);

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> client().heartbeat().get(5, TimeUnit.SECONDS));

        ApiException api = assertInstanceOf(ApiException.class, thrown.getCause(),
                "an empty 2xx body completes exceptionally with ApiException, not a null DTO");
        assertEquals("empty response from service", api.getMessage(),
                "the empty-body ApiException carries a stable message");
    }

    @Test
    void untrustedErrorMessageIsStrippedOfControlCharsAndCapped() {
        String hostile = "line one\nline two\tcol\r\ninjected" + "X".repeat(500);
        respond("/presence/heartbeat", 400,
                "{\"error\":{\"message\":" + jsonString(hostile) + "}}");

        ExecutionException thrown = assertThrows(ExecutionException.class,
                () -> client().heartbeat().get(5, TimeUnit.SECONDS));

        ApiException api = assertInstanceOf(ApiException.class, thrown.getCause());
        String message = api.getMessage();
        assertFalse(message.contains("\n"), "newlines are stripped from the surfaced message");
        assertFalse(message.contains("\r"), "carriage returns are stripped");
        assertFalse(message.contains("\t"), "tabs are stripped");
        assertTrue(message.length() <= 200, "the message is capped at 200 chars, was " + message.length());
        assertTrue(message.startsWith("line one line two col injected"),
                "control runs collapse to single spaces, the visible text is preserved");
    }

    @Test
    void anOversizedResponseBodyFailsInsteadOfBufferingUnbounded() {
        // why: the body cap is 4 MiB; a 5 MiB 2xx body must complete the call exceptionally
        // (CWE-400 defence-in-depth) rather than be buffered whole.
        respond("/presence/heartbeat", 200, "{\"status\":\"" + "A".repeat(5 * 1024 * 1024) + "\"}");

        assertThrows(ExecutionException.class,
                () -> client().heartbeat().get(10, TimeUnit.SECONDS),
                "a response past the byte cap fails rather than buffering without bound");
    }

    /** Minimal JSON string literal (quoted + the two escapes our payloads use). */
    private static String jsonString(String raw) {
        return "\"" + raw.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\"";
    }
}
