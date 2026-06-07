package com.loontail.network.core.relay;

import com.loontail.network.core.diag.Log;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.concurrent.CompletableFuture;

/**
 * Guest side of the relay. Opens a loopback listener; when Minecraft connects
 * (via Direct Connect to {@code localhost:<port>}), it tunnels that connection
 * over the relay WebSocket to the host's world.
 *
 * TODO(relay): support reconnection and multiple sequential connects; the MVP
 * accepts a single connection per relay session.
 */
public final class GuestRelay {

    private final HttpClient httpClient;
    private final String wsBaseUrl;
    private final java.util.UUID relaySessionId;
    private final String ticketToken;
    private final Log log;

    // why: a teardown that fires while the WebSocket handshake is in flight must not orphan the
    // tunnel — set first in close(), checked in the async .thenAccept so a late pump assignment
    // self-closes instead of leaking the pump and the accepted Minecraft socket (audit core-relay#5).
    private static final int READ_TIMEOUT_MILLIS = 30_000;

    private volatile ServerSocket serverSocket;
    private volatile SocketWebSocketPump pump;
    private volatile boolean closed;

    public GuestRelay(HttpClient httpClient, String wsBaseUrl,
                      java.util.UUID relaySessionId, String ticketToken, Log log) {
        this.httpClient = httpClient;
        this.wsBaseUrl = wsBaseUrl;
        this.relaySessionId = relaySessionId;
        this.ticketToken = ticketToken;
        this.log = log;
    }

    /**
     * Bind a loopback listener and return its port. Minecraft should Direct
     * Connect to {@code 127.0.0.1:<port>}. The accept + tunnel happens async.
     */
    public CompletableFuture<Integer> start() {
        CompletableFuture<Integer> portFuture = new CompletableFuture<>();
        try {
            // Bind the IPv4 loopback explicitly. JoinController hands Minecraft the literal
            // "127.0.0.1:<port>", so the listener must live on 127.0.0.1. getLoopbackAddress() can
            // resolve to the IPv6 loopback (::1) depending on the JVM's IPv6 configuration, which leaves
            // Minecraft's IPv4 connect refused ("Connection refused: getsockopt") even though the socket
            // is bound — observed under Forge where the JVM preferred ::1.
            ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
            this.serverSocket = server;
            int port = server.getLocalPort();

            Thread acceptThread = new Thread(() -> acceptAndTunnel(server), "loontail-relay-guest");
            acceptThread.setDaemon(true);
            acceptThread.start();

            portFuture.complete(port);
        } catch (IOException ex) {
            portFuture.completeExceptionally(ex);
        }
        return portFuture;
    }

    private void acceptAndTunnel(ServerSocket server) {
        try {
            Socket minecraftSocket = server.accept();
            minecraftSocket.setTcpNoDelay(true);
            // A half-open peer must not park this daemon reader forever; a read timeout makes the
            // pump's blocking read() wake so the tunnel is torn down (audit xcut-security#69).
            minecraftSocket.setSoTimeout(READ_TIMEOUT_MILLIS);
            // Only one tunnel per session for the MVP.
            server.close();

            URI uri = URI.create(wsBaseUrl + "/relay/" + relaySessionId + "?role=guest");
            bridge(SocketWebSocketPump.start(httpClient, uri, ticketToken, minecraftSocket, log),
                    minecraftSocket);
        } catch (SocketTimeoutException ex) {
            log.debug("guest relay accept timed out: " + ex);
        } catch (IOException ex) {
            log.debug("guest relay accept ended: " + ex);
        }
    }

    // why: the closed-path teardown wiring, factored out so the teardown-during-handshake race is
    // driven deterministically from a test with a manually-completed pump future. Behavior-neutral —
    // the production accept path calls exactly this.
    void bridge(CompletableFuture<SocketWebSocketPump> pumpFuture, Socket minecraftSocket) {
        pumpFuture
                .thenAccept(started -> {
                    this.pump = started;
                    if (closed) {
                        started.close();
                        closeQuietly(minecraftSocket);
                        return;
                    }
                    log.info("Guest relay tunnel established");
                })
                .exceptionally(error -> {
                    log.warn("Guest relay failed to connect", error);
                    closeQuietly(minecraftSocket);
                    return null;
                });
    }

    public void close() {
        closed = true;
        ServerSocket server = serverSocket;
        if (server != null) {
            closeQuietly(server);
        }
        SocketWebSocketPump activePump = pump;
        if (activePump != null) {
            activePump.close();
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        try {
            closeable.close();
        } catch (IOException ignored) {
            // Nothing actionable.
        }
    }
}
