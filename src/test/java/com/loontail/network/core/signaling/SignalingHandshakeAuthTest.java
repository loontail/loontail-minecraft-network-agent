package com.loontail.network.core.signaling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.diag.TestLog;
import com.sun.net.httpserver.HttpServer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Pins the signaling WebSocket handshake auth contract: the network session token
 * must travel in the {@code Authorization: Bearer} header and must NOT appear in
 * the request URL (no {@code ?token=}). A tiny loopback HTTP server captures the
 * upgrade request; the handshake is expected to fail (we answer 400), but by then
 * the client has already put its auth on the wire. Guards against a regression to
 * a query-param token — which the service would reject and which leaks the secret
 * into proxy/access logs (the bug class that broke signaling + relay-join once).
 */
@Tag("integration")
class SignalingHandshakeAuthTest {

    private static final String TOKEN = "regression-test-token-abc123";

    @Test
    void tokenTravelsInTheAuthorizationHeaderNotTheUrl() throws Exception {
        HttpServer server =
                HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<URI> requestUri = new AtomicReference<>();
        CountDownLatch received = new CountDownLatch(1);

        server.createContext("/signaling", exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestUri.set(exchange.getRequestURI());
            received.countDown();
            exchange.sendResponseHeaders(400, -1); // refuse the upgrade; we have what we need
            exchange.close();
        });
        server.start();

        int port = server.getAddress().getPort();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "test-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        SignalingClient client = new SignalingClient(
                "ws://127.0.0.1:" + port, () -> TOKEN, new NoopListener(), TestLog.NOOP,
                HttpClient.newHttpClient(), scheduler);
        try {
            client.connect();
            assertTrue(received.await(5, TimeUnit.SECONDS),
                    "signaling client sent a handshake to the server");
            assertEquals("Bearer " + TOKEN, authHeader.get(),
                    "token travels in the Authorization header");
            assertEquals("/signaling", requestUri.get().getPath(),
                    "handshake hits the /signaling path");
            assertNull(requestUri.get().getRawQuery(),
                    "token must NOT be in the URL (no ?token= leak)");
        } finally {
            client.disconnect();
            scheduler.shutdownNow();
            server.stop(0);
        }
    }

    /** A listener that ignores everything — the handshake never reaches event dispatch. */
    private static final class NoopListener implements ServerEventListener {
        @Override public void onFriendRequest(UUID r, Dtos.UserDto u) {}
        @Override public void onFriendRequestAccepted(UUID r, Dtos.UserDto u) {}
        @Override public void onJoinRequest(UUID r, UUID w, Dtos.UserDto u) {}
        @Override public void onJoinRequestAccepted(UUID r, Dtos.JoinTicketDto t) {}
        @Override public void onJoinRequestDeclined(UUID r) {}
        @Override public void onGuestArriving(UUID r, UUID w, Dtos.UserDto u) {}
        @Override public void onWorldInvite(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto h) {}
        @Override public void onInviteApprovalRequest(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto b) {}
        @Override public void onFriendRequestDeclined(UUID r) {}
        @Override public void onFriendRemoved(UUID u) {}
        @Override public void onPresenceUpdate(UUID u) {}
        @Override public void onWorldPolicyChanged(UUID w, String p) {}
    }
}
