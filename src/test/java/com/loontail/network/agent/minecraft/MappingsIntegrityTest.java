package com.loontail.network.agent.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.agent.minecraft.MappingProvider.Manifest;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Integrity pin for {@link MappingProvider}'s download path (ADR-0024 / W4-T10), driven against a
 * loopback {@link HttpServer} on {@code 127.0.0.1:0}, fully offline. The download mechanics
 * (status + SHA-1 + size verification, atomic sibling-temp write, redirect following) are exercised
 * through the package-private {@link MappingProvider#download} seam with a loopback client; the
 * HTTPS-only enforcement is exercised end-to-end through the public {@link MappingProvider#load} with
 * a temp {@code versions/<v>/<v>.json} whose {@code client_mappings.url} is plaintext.
 *
 * <p>These assertions describe the NEW safe behavior:
 * <ul>
 *   <li>a SHA-1 (or size) mismatch fails the download and never writes the cache;</li>
 *   <li>the write is atomic — a verified sibling temp is moved onto {@code client.txt}, leaving no
 *       {@code .part} sibling and never a half-written final file;</li>
 *   <li>a non-{@code https} {@code client_mappings.url} is rejected before any request;</li>
 *   <li>a 3xx redirect is followed ({@link HttpClient.Redirect#NORMAL});</li>
 *   <li>the {@link MappingSource.IdentityRuntime} (26.x deobfuscated) bypass never touches the
 *       network.</li>
 * </ul>
 */
@Tag("integration")
class MappingsIntegrityTest {

    private static final String OBF_VERSION = "1.21.4";
    private static final Set<String> KEEP = Set.of("net.minecraft.client.Foo");

    /** A minimal valid ProGuard mapping body (31 bytes) with a known SHA-1. */
    private static final String FAKE_CLIENT_TXT = "net.minecraft.client.Foo -> a:\n";
    private static final long FAKE_SIZE = 31;
    private static final String FAKE_SHA1 = "e64e8576596bd421a79678dcd93b4ac324f473da";

    private HttpServer server;
    private final AtomicInteger mappingsRequests = new AtomicInteger(0);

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

    private String mappingsUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/client.txt";
    }

    /** Serve the fake client.txt body at /client.txt, counting how many times it is fetched. */
    private void serveClientTxt(String body) {
        server.createContext("/client.txt", countingHandler(body));
    }

    private HttpHandler countingHandler(String body) {
        return exchange -> {
            mappingsRequests.incrementAndGet();
            writeBody(exchange, body);
        };
    }

    private static void writeBody(HttpExchange exchange, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, payload.length);
        exchange.getResponseBody().write(payload);
        exchange.close();
    }

    private Path writeVersionJsonPointingAtServer(Path gameDir) throws IOException {
        Path versionDir = gameDir.resolve("versions").resolve(OBF_VERSION);
        Files.createDirectories(versionDir);
        String json = "{\"downloads\":{\"client_mappings\":{\"url\":\"" + mappingsUrl() + "\"}}}";
        Files.writeString(versionDir.resolve(OBF_VERSION + ".json"), json, StandardCharsets.UTF_8);
        return versionDir.resolve("client.txt");
    }

    /** The names of any leftover sibling temp parts the atomic write should have cleaned up. */
    private static List<String> tempParts(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries.map(p -> p.getFileName().toString())
                    .filter(name -> name.endsWith(".part"))
                    .toList();
        }
    }

    // --- download mechanics (via the package-private seam, loopback client) -----

    @Test
    void verifiedDownloadIsWrittenAtomicallyOntoTheCachePath(@TempDir Path versionDir)
            throws IOException, InterruptedException {
        Files.createDirectories(versionDir);
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = versionDir.resolve("client.txt");

        MappingProvider.download(MappingProvider.downloadClient(),
                new Manifest(mappingsUrl(), FAKE_SHA1, FAKE_SIZE), cached);

        assertEquals(1, mappingsRequests.get(), "exactly one download");
        assertTrue(Files.isRegularFile(cached), "the verified bytes land on client.txt");
        assertEquals(FAKE_CLIENT_TXT, Files.readString(cached, StandardCharsets.UTF_8),
                "the served bytes are written verbatim");
        assertEquals(List.of(), tempParts(versionDir),
                "the atomic move leaves no sibling .part temp behind");
    }

    @Test
    void aNon200ResponseFailsTheDownloadAndWritesNothing(@TempDir Path versionDir) throws IOException {
        server.createContext("/client.txt", exchange -> {
            mappingsRequests.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        Path cached = versionDir.resolve("client.txt");

        assertThrows(IOException.class, () -> MappingProvider.download(MappingProvider.downloadClient(),
                new Manifest(mappingsUrl(), FAKE_SHA1, FAKE_SIZE), cached));

        assertFalse(Files.isRegularFile(cached), "a non-200 download leaves no cached client.txt");
        assertEquals(List.of(), tempParts(versionDir), "the failed download leaves no sibling .part temp");
    }

    @Test
    void shaMismatchFailsTheDownloadAndDeletesTheTempLeavingNoCache(@TempDir Path versionDir)
            throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT); // body whose real SHA-1 will not match the declared sha1
        Path cached = versionDir.resolve("client.txt");
        Manifest badSha = new Manifest(mappingsUrl(),
                "0000000000000000000000000000000000000000", FAKE_SIZE);

        IOException failure = assertThrows(IOException.class,
                () -> MappingProvider.download(MappingProvider.downloadClient(), badSha, cached));

        assertTrue(failure.getMessage().contains("SHA-1"), "the failure is the SHA-1 mismatch");
        assertFalse(Files.isRegularFile(cached), "a SHA-1 mismatch must leave no cached client.txt");
        assertEquals(List.of(), tempParts(versionDir),
                "a SHA-1 mismatch must delete the sibling temp (no poisoned cache)");
    }

    @Test
    void sizeMismatchFailsTheDownloadBeforeHashing(@TempDir Path versionDir) throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = versionDir.resolve("client.txt");
        Manifest wrongSize = new Manifest(mappingsUrl(), FAKE_SHA1, FAKE_SIZE + 1);

        IOException failure = assertThrows(IOException.class,
                () -> MappingProvider.download(MappingProvider.downloadClient(), wrongSize, cached));

        assertTrue(failure.getMessage().contains("size"), "the failure is the size mismatch");
        assertFalse(Files.isRegularFile(cached), "a size mismatch must leave no cached client.txt");
        assertEquals(List.of(), tempParts(versionDir), "a size mismatch must delete the sibling temp");
    }

    @Test
    void redirectIsFollowed(@TempDir Path versionDir) throws IOException, InterruptedException {
        int port = server.getAddress().getPort();
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "http://127.0.0.1:" + port + "/client.txt");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = versionDir.resolve("client.txt");
        Manifest viaRedirect = new Manifest("http://127.0.0.1:" + port + "/redirect", FAKE_SHA1, FAKE_SIZE);

        // The production client uses Redirect.NORMAL, so a 3xx is followed (not aborted).
        MappingProvider.download(MappingProvider.downloadClient(), viaRedirect, cached);

        assertTrue(Files.isRegularFile(cached), "the redirected download is followed and cached");
        assertEquals(FAKE_CLIENT_TXT, Files.readString(cached, StandardCharsets.UTF_8),
                "the redirected body is written verbatim");
    }

    // --- HTTPS-only + identity bypass (end-to-end through the public load) -------

    @Test
    void httpMappingsUrlIsRejectedBeforeAnyRequest(@TempDir Path gameDir) throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = writeVersionJsonPointingAtServer(gameDir); // mappingsUrl() is http://

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertInstanceOf(MappingSource.DownloadFailed.class, loaded.source(),
                "an http:// mappings url -> DOWNLOAD_FAILED (HTTPS-only)");
        assertFalse(loaded.usable(), "an http:// mappings url must be rejected");
        assertEquals(0, mappingsRequests.get(), "no plaintext request is even attempted");
        assertFalse(Files.isRegularFile(cached), "a rejected url leaves no cached client.txt");
    }

    @Test
    void identityRuntimeBypassNeverTouchesTheNetwork(@TempDir Path gameDir) throws IOException {
        // A calendar (>= 26.1) version with no metadata must short-circuit to IdentityRuntime
        // WITHOUT any download — the 26.x deobfuscated bypass W4-T10 must preserve.
        Files.createDirectories(gameDir.resolve("versions").resolve("26.1.2"));

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "26.1.2", KEEP);

        assertEquals(0, mappingsRequests.get(), "the identity (26.x) path performs no download");
        assertInstanceOf(MappingSource.IdentityRuntime.class, loaded.source(),
                "26.1.2 without metadata -> IDENTITY_RUNTIME");
        assertTrue(loaded.usable(), "identity runtime is usable");
        assertEquals("net.minecraft.client.Foo",
                loaded.table().runtimeClass("net.minecraft.client.Foo"),
                "identity resolves every name to itself (no obfuscation table)");
    }
}
