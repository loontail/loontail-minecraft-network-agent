package com.loontail.network.core.relay;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.diag.TestLog;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Round-trip pin for {@link SocketWebSocketPump}, the relay byte-mover, before the W4-T03 teardown
 * race fix. Drives the pump over a real loopback {@link Socket} pair plus a fake {@link java.net.http.WebSocket}
 * via the package-private {@code startWith(...)} seam, and separately drives the real
 * {@code start(...)} against a loopback {@link HttpServer} to pin the handshake auth header.
 * Everything is offline and bounded by {@link org.junit.jupiter.api.Assertions#assertTimeout}.
 *
 * <p>Pins:
 * <ul>
 *   <li>socket &rarr; WebSocket: bytes written to the peer socket arrive as binary frames;</li>
 *   <li>WebSocket &rarr; socket: an inbound binary frame is written verbatim to the socket;</li>
 *   <li>the relay handshake carries {@code Authorization: Bearer <token>} (and not in the URL);</li>
 *   <li>{@code close()} is idempotent: a second call aborts nothing more (abort fires exactly once).</li>
 * </ul>
 *
 * <p>W4-T03 adds the teardown-vs-pump race assertions on {@link GuestRelay}/{@link HostRelay}: a
 * {@code close()} that fires WHILE the WebSocket handshake is still in flight must not orphan the
 * tunnel — when the handshake then completes the relay self-closes the pump and the accepted/LAN
 * socket. Both relays expose a package-private {@code bridge(...)} seam taking a manually-completed
 * pump future so the {@code .thenAccept}-after-{@code close} ordering is driven deterministically,
 * fully offline.
 */
@Tag("integration")
class SocketWebSocketPumpRoundTripTest {

    @Test
    void socketBytesAreForwardedAsBinaryFrames() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            try (SocketPair pair = SocketPair.open()) {
                FakeWebSocket ws = new FakeWebSocket();
                SocketWebSocketPump pump =
                        SocketWebSocketPump.startWith(pair.pumpSide(), ws, TestLog.NOOP);
                try {
                    byte[] payload = "hello-over-the-relay".getBytes(StandardCharsets.UTF_8);
                    OutputStream peerOut = pair.peerSide().getOutputStream();
                    peerOut.write(payload);
                    peerOut.flush();

                    byte[] framed = ws.nextSentFrame(5, TimeUnit.SECONDS);
                    assertNotNull(framed, "the pump forwards socket bytes as a binary frame");
                    assertArrayEquals(payload, framed,
                            "socket -> WebSocket bytes arrive verbatim on the wire");
                } finally {
                    pump.close();
                }
            }
        });
    }

    @Test
    void inboundBinaryFramesAreWrittenToTheSocket() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            try (SocketPair pair = SocketPair.open()) {
                FakeWebSocket ws = new FakeWebSocket();
                SocketWebSocketPump pump =
                        SocketWebSocketPump.startWith(pair.pumpSide(), ws, TestLog.NOOP);
                try {
                    byte[] payload = "down-to-minecraft".getBytes(StandardCharsets.UTF_8);
                    pump.onBinary(ws, ByteBuffer.wrap(payload), true);

                    byte[] received = readExactly(pair.peerSide().getInputStream(), payload.length);
                    assertArrayEquals(payload, received,
                            "WebSocket -> socket bytes are written verbatim to the socket");
                } finally {
                    pump.close();
                }
            }
        });
    }

    @Test
    void closeIsIdempotent() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            try (SocketPair pair = SocketPair.open()) {
                FakeWebSocket ws = new FakeWebSocket();
                SocketWebSocketPump pump =
                        SocketWebSocketPump.startWith(pair.pumpSide(), ws, TestLog.NOOP);

                pump.close();
                pump.close();
                pump.close();

                assertEquals(1, ws.abortCount(),
                        "close() aborts the WebSocket exactly once however many times it is called");
                assertTrue(pair.pumpSide().isClosed(), "close() closes the pumped socket");
            }
        });
    }

    @Test
    void handshakeCarriesBearerTokenInTheAuthorizationHeader() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            String token = "relay-pump-token-456";
            HttpServer server =
                    HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            AtomicReference<String> authHeader = new AtomicReference<>();
            AtomicReference<URI> requestUri = new AtomicReference<>();
            CountDownLatch received = new CountDownLatch(1);
            server.createContext("/relay/session", exchange -> {
                authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
                requestUri.set(exchange.getRequestURI());
                received.countDown();
                exchange.sendResponseHeaders(400, -1); // refuse the upgrade; we have the header
                exchange.close();
            });
            server.start();

            HttpClient httpClient = HttpClient.newHttpClient();
            Socket socket = new Socket();
            int port = server.getAddress().getPort();
            URI uri = URI.create("ws://127.0.0.1:" + port + "/relay/session");
            try {
                SocketWebSocketPump.start(httpClient, uri, token, socket, TestLog.NOOP);
                assertTrue(received.await(5, TimeUnit.SECONDS),
                        "the pump sends a WebSocket upgrade to the server");
                assertEquals("Bearer " + token, authHeader.get(),
                        "the relay token travels in the Authorization header");
                assertEquals("/relay/session", requestUri.get().getPath(), "the handshake hits the relay path");
                assertTrue(requestUri.get().getRawQuery() == null
                                || !requestUri.get().getRawQuery().contains(token),
                        "the token must NOT leak into the request URL");
            } finally {
                closeQuietly(socket);
                server.stop(0);
            }
        });
    }

    @Test
    void guestTeardownDuringHandshakeClosesThePumpAndSocketWhenItCompletes() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            try (SocketPair pair = SocketPair.open()) {
                FakeWebSocket ws = new FakeWebSocket();
                SocketWebSocketPump pump =
                        SocketWebSocketPump.startWith(pair.pumpSide(), ws, TestLog.NOOP);
                GuestRelay relay = new GuestRelay(
                        HttpClient.newHttpClient(), "ws://127.0.0.1:0",
                        UUID.randomUUID(), "ticket", TestLog.NOOP);

                // Handshake still in flight (future not yet completed).
                CompletableFuture<SocketWebSocketPump> handshake = new CompletableFuture<>();
                relay.bridge(handshake, pair.pumpSide());

                // Teardown fires DURING the handshake: sets closed first, but pump is still null.
                relay.close();
                assertEquals(0, ws.abortCount(),
                        "nothing to close yet — the pump is not assigned mid-handshake");

                // Handshake now completes: the closed-path must self-close the orphan.
                handshake.complete(pump);

                assertTrue(awaitTrue(() -> ws.abortCount() == 1),
                        "a teardown-during-handshake closes the late-arriving pump (no orphan)");
                assertTrue(awaitTrue(() -> pair.pumpSide().isClosed()),
                        "a teardown-during-handshake closes the accepted Minecraft socket (no orphan)");
            }
        });
    }

    @Test
    void hostTeardownDuringHandshakeClosesThePumpAndSocketWhenItCompletes() {
        assertTimeout(Duration.ofSeconds(5), () -> {
            try (SocketPair pair = SocketPair.open()) {
                FakeWebSocket ws = new FakeWebSocket();
                SocketWebSocketPump pump =
                        SocketWebSocketPump.startWith(pair.pumpSide(), ws, TestLog.NOOP);
                HostRelay relay = new HostRelay(
                        HttpClient.newHttpClient(), "ws://127.0.0.1:0",
                        UUID.randomUUID(), "session", 12345, TestLog.NOOP);

                CompletableFuture<SocketWebSocketPump> handshake = new CompletableFuture<>();
                relay.bridge(handshake, pair.pumpSide());

                relay.close();
                assertEquals(0, ws.abortCount(),
                        "nothing to close yet — the pump is not assigned mid-handshake");

                handshake.complete(pump);

                assertTrue(awaitTrue(() -> ws.abortCount() == 1),
                        "a teardown-during-handshake closes the late-arriving pump (no orphan)");
                assertTrue(awaitTrue(() -> pair.pumpSide().isClosed()),
                        "a teardown-during-handshake closes the LAN socket (no orphan)");
            }
        });
    }

    /** Spin briefly for an async closed-path teardown to land; bounded by the enclosing timeout. */
    private static boolean awaitTrue(java.util.function.BooleanSupplier condition)
            throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(5);
        }
        return condition.getAsBoolean();
    }

    private static byte[] readExactly(InputStream in, int length) throws IOException {
        byte[] buffer = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(buffer, offset, length - offset);
            if (read < 0) {
                throw new IOException("stream closed after " + offset + " of " + length + " bytes");
            }
            offset += read;
        }
        return buffer;
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // best-effort
        }
    }

    /** A connected loopback socket pair: one end fed to the pump, the other driven by the test. */
    private record SocketPair(ServerSocket listener, Socket pumpSide, Socket peerSide)
            implements AutoCloseable {

        static SocketPair open() throws IOException {
            ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
            Socket pumpSide = new Socket(InetAddress.getLoopbackAddress(), listener.getLocalPort());
            Socket peerSide = listener.accept();
            pumpSide.setTcpNoDelay(true);
            peerSide.setTcpNoDelay(true);
            return new SocketPair(listener, pumpSide, peerSide);
        }

        @Override
        public void close() throws IOException {
            closeQuietly(peerSide);
            closeQuietly(pumpSide);
            listener.close();
        }
    }

    /**
     * A fake {@link java.net.http.WebSocket} that records {@code sendBinary} payloads and counts
     * {@code abort()} calls. {@code sendBinary} returns a completed future so the pump's
     * {@code join()} on the send does not block.
     */
    private static final class FakeWebSocket implements java.net.http.WebSocket {
        private final BlockingQueue<byte[]> sent = new LinkedBlockingQueue<>();
        private final AtomicInteger aborts = new AtomicInteger(0);

        byte[] nextSentFrame(long timeout, TimeUnit unit) throws InterruptedException {
            return sent.poll(timeout, unit);
        }

        int abortCount() {
            return aborts.get();
        }

        @Override
        public CompletableFuture<java.net.http.WebSocket> sendText(CharSequence data, boolean last) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<java.net.http.WebSocket> sendBinary(ByteBuffer data, boolean last) {
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            sent.add(bytes);
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<java.net.http.WebSocket> sendPing(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<java.net.http.WebSocket> sendPong(ByteBuffer message) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public CompletableFuture<java.net.http.WebSocket> sendClose(int statusCode, String reason) {
            return CompletableFuture.completedFuture(this);
        }

        @Override
        public void request(long n) {
        }

        @Override
        public String getSubprotocol() {
            return "";
        }

        @Override
        public boolean isOutputClosed() {
            return false;
        }

        @Override
        public boolean isInputClosed() {
            return false;
        }

        @Override
        public void abort() {
            aborts.incrementAndGet();
        }
    }
}
