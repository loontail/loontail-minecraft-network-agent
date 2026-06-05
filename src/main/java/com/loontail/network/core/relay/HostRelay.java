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

    // why: a teardown that fires while the WebSocket handshake is in flight must not orphan the
    // tunnel — set first in close(), checked in the async .thenAccept so a late pump assignment
    // self-closes instead of leaking the pump and the LAN socket (audit core-relay#5).
    private static final int READ_TIMEOUT_MILLIS = 30_000;

    private volatile Socket lanSocket;
    private volatile SocketWebSocketPump pump;
    private volatile boolean closed;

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
        Socket socket;
        try {
            socket = new Socket(InetAddress.getLoopbackAddress(), lanPort);
            socket.setTcpNoDelay(true);
            // A half-open peer must not park the relay reader forever; a read timeout makes the
            // pump's blocking read() wake so the tunnel is torn down (audit xcut-security#69).
            socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        } catch (IOException ex) {
            return CompletableFuture.failedFuture(ex);
        }
        this.lanSocket = socket;

        URI uri = URI.create(wsBaseUrl + "/relay/" + relaySessionId + "?role=host");
        return bridge(SocketWebSocketPump.start(httpClient, uri, sessionToken, socket, log), socket);
    }

    // why: the closed-path teardown wiring, factored out so the teardown-during-handshake race is
    // driven deterministically from a test with a manually-completed pump future. Behavior-neutral —
    // the production start path calls exactly this.
    CompletableFuture<Void> bridge(CompletableFuture<SocketWebSocketPump> pumpFuture, Socket socket) {
        return pumpFuture.thenAccept(started -> {
            this.pump = started;
            if (closed) {
                started.close();
                closeQuietly(socket);
            }
        });
    }

    public void close() {
        closed = true;
        SocketWebSocketPump activePump = pump;
        if (activePump != null) {
            activePump.close();
        }
        // why: if teardown beat the pump assignment, the pump is still null but the LAN socket is
        // already open — close it here so the closed-path .thenAccept (which also closes it) and
        // this branch together guarantee the socket is reclaimed however the race resolves.
        if (activePump == null) {
            Socket socket = lanSocket;
            if (socket != null) {
                closeQuietly(socket);
            }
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
