package com.loontail.network.core.relay;

import com.loontail.network.core.diag.Log;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * Bridges a connected TCP {@link Socket} to a relay WebSocket, turning the
 * relay into a TCP-over-WebSocket tunnel. Bytes read from the socket are sent
 * as binary WebSocket frames; binary frames received are written back to the
 * socket. Each direction runs without blocking the game thread.
 */
public final class SocketWebSocketPump implements WebSocket.Listener {

    private static final int READ_BUFFER_SIZE = 16 * 1024;

    private final Socket socket;
    private final Log log;
    private volatile WebSocket webSocket;
    private volatile boolean closed;

    private SocketWebSocketPump(Socket socket, Log log) {
        this.socket = socket;
        this.log = log;
    }

    /**
     * Open a WebSocket to {@code uri} (authenticated with {@code authToken} via the
     * {@code Authorization} handshake header, if present) and start pumping bytes to/from
     * {@code socket}. Completes when the WebSocket handshake finishes.
     */
    public static CompletableFuture<SocketWebSocketPump> start(
            HttpClient httpClient, URI uri, String authToken, Socket socket, Log log) {
        SocketWebSocketPump pump = new SocketWebSocketPump(socket, log);
        WebSocket.Builder builder = httpClient.newWebSocketBuilder();
        if (authToken != null && !authToken.isBlank()) {
            // Auth via the handshake Authorization header keeps the token out of the URL
            // (and thus out of proxy/server/APM access logs), unlike a ?token= query param.
            builder.header("Authorization", "Bearer " + authToken);
        }
        return builder.buildAsync(uri, pump)
                .thenApply(ws -> {
                    pump.webSocket = ws;
                    return pump;
                });
    }

    // why: test seam — bridge a prebuilt (in tests, fake) WebSocket onto a socket without a live
    // relay server, exercising the exact onOpen start path. No production caller; behavior-neutral.
    static SocketWebSocketPump startWith(Socket socket, WebSocket webSocket, Log log) {
        SocketWebSocketPump pump = new SocketWebSocketPump(socket, log);
        pump.onOpen(webSocket);
        return pump;
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        this.webSocket = webSocket;
        webSocket.request(1);
        Thread reader = new Thread(this::pumpSocketToWebSocket, "loontail-relay-reader");
        reader.setDaemon(true);
        reader.start();
    }

    @Override
    public CompletionStage<?> onBinary(WebSocket webSocket, ByteBuffer data, boolean last) {
        try {
            byte[] bytes = new byte[data.remaining()];
            data.get(bytes);
            OutputStream out = socket.getOutputStream();
            out.write(bytes);
            out.flush();
        } catch (IOException ex) {
            close();
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        close();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        log.warn("Relay tunnel error", error);
        close();
    }

    private void pumpSocketToWebSocket() {
        byte[] buffer = new byte[READ_BUFFER_SIZE];
        try {
            InputStream in = socket.getInputStream();
            int read;
            while (!closed && (read = in.read(buffer)) != -1) {
                if (read == 0) {
                    continue;
                }
                ByteBuffer frame = ByteBuffer.wrap(buffer.clone(), 0, read);
                // Serialize sends: the API forbids overlapping sendBinary calls.
                webSocket.sendBinary(frame, true).toCompletableFuture().join();
            }
        } catch (IOException ex) {
            // Socket closed locally; fall through to teardown.
        } catch (RuntimeException ex) {
            log.debug("relay send failed: " + ex);
        } finally {
            sendCloseQuietly();
            close();
        }
    }

    private void sendCloseQuietly() {
        WebSocket ws = webSocket;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "done");
            } catch (RuntimeException ignored) {
                // Already closing.
            }
        }
    }

    /** Tear down both the socket and the WebSocket. Idempotent. */
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            socket.close();
        } catch (IOException ignored) {
            // Nothing actionable.
        }
        WebSocket ws = webSocket;
        if (ws != null) {
            ws.abort();
        }
    }
}
