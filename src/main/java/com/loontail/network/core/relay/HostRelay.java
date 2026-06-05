package com.loontail.network.core.relay;

import com.loontail.network.core.diag.Log;

import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Host side of the relay. For each arriving guest the host opens a relay
 * WebSocket and bridges it to its own LAN world socket, so the guest's traffic
 * reaches the integrated server.
 *
 * TODO(relay): one {@link HostRelay} per guest today; a future version can
 * multiplex or pool LAN connections.
 */
public final class HostRelay {

    private final HttpClient httpClient;
    private final String wsBaseUrl;
    private final UUID relaySessionId;
    private final String sessionToken;
    private final int lanPort;
    private final Log log;

    private volatile SocketWebSocketPump pump;

    public HostRelay(HttpClient httpClient, String wsBaseUrl, UUID relaySessionId,
                     String sessionToken, int lanPort, Log log) {
        this.httpClient = httpClient;
        this.wsBaseUrl = wsBaseUrl;
        this.relaySessionId = relaySessionId;
        this.sessionToken = sessionToken;
        this.lanPort = lanPort;
        this.log = log;
    }

    /** Connect to the local LAN world and bridge it to the relay. */
    public CompletableFuture<Void> start() {
        Socket lanSocket;
        try {
            lanSocket = new Socket(InetAddress.getLoopbackAddress(), lanPort);
            lanSocket.setTcpNoDelay(true);
        } catch (IOException ex) {
            return CompletableFuture.failedFuture(ex);
        }

        URI uri = URI.create(wsBaseUrl + "/relay/" + relaySessionId + "?role=host");
        return SocketWebSocketPump.start(httpClient, uri, sessionToken, lanSocket, log)
                .thenAccept(started -> this.pump = started);
    }

    public void close() {
        SocketWebSocketPump activePump = pump;
        if (activePump != null) {
            activePump.close();
        }
    }
}
