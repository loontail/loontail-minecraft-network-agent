package com.loontail.network.core.relay;

import com.loontail.network.core.diag.Log;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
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

    private volatile ServerSocket serverSocket;
    private volatile SocketWebSocketPump pump;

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
            ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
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
            // Only one tunnel per session for the MVP.
            server.close();

            URI uri = URI.create(wsBaseUrl + "/relay/" + relaySessionId + "?role=guest");
            SocketWebSocketPump.start(httpClient, uri, ticketToken, minecraftSocket, log)
                    .thenAccept(started -> {
                        this.pump = started;
                        log.info("Guest relay tunnel established");
                    })
                    .exceptionally(error -> {
                        log.warn("Guest relay failed to connect", error);
                        closeQuietly(minecraftSocket);
                        return null;
                    });
        } catch (IOException ex) {
            log.debug("guest relay accept ended: " + ex);
        }
    }

    public void close() {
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
