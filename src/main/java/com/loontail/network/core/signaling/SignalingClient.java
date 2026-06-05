package com.loontail.network.core.signaling;

import com.loontail.network.core.diag.Log;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Maintains the per-user signaling WebSocket and dispatches server events to a
 * {@link ServerEventListener}. Reconnects automatically while running.
 */
public class SignalingClient implements WebSocket.Listener {

    private static final long RECONNECT_BASE_SECONDS = 5;
    private static final long RECONNECT_MAX_SECONDS = 60;
    private static final int MAX_MESSAGE_CHARS = 1 << 20; // 1 MiB guard against an unbounded frame

    private final HttpClient httpClient;
    private final String wsBaseUrl;
    private final Supplier<String> tokenSupplier;
    private final SignalEventCodec codec;
    private final Log log;
    private final ScheduledExecutorService scheduler;
    private final StringBuilder messageBuffer = new StringBuilder();

    private final AtomicBoolean reconnectPending = new AtomicBoolean(false);
    private volatile boolean running;
    private volatile WebSocket webSocket;
    private volatile long reconnectDelaySeconds = RECONNECT_BASE_SECONDS;

    public SignalingClient(String wsBaseUrl, Supplier<String> tokenSupplier,
                           ServerEventListener listener, Log log,
                           HttpClient httpClient, ScheduledExecutorService scheduler) {
        this.wsBaseUrl = wsBaseUrl;
        this.tokenSupplier = tokenSupplier;
        this.codec = new SignalEventCodec(listener, log);
        this.log = log;
        this.httpClient = httpClient;
        this.scheduler = scheduler;
    }

    public void connect() {
        running = true;
        openSocket();
    }

    public void disconnect() {
        running = false;
        WebSocket ws = webSocket;
        if (ws != null) {
            ws.abort();
        }
        // The scheduler is shared and centrally owned; disconnect stops reconnecting
        // (running=false) but never shuts the injected scheduler down.
    }

    private void openSocket() {
        String token = tokenSupplier.get();
        if (token == null || token.isBlank()) {
            scheduleReconnect();
            return;
        }
        // Auth via the handshake Authorization header keeps the token out of the URL (and thus
        // out of proxy/server/APM access logs), unlike a ?token= query param.
        URI uri = URI.create(wsBaseUrl + "/signaling");
        httpClient.newWebSocketBuilder()
                .header("Authorization", "Bearer " + token)
                .buildAsync(uri, this)
                .whenComplete((ws, error) -> {
                    if (error != null) {
                        log.warn("Signaling connect failed; will retry", error);
                        scheduleReconnect();
                    } else {
                        this.webSocket = ws;
                    }
                });
    }

    private void scheduleReconnect() {
        if (!running || scheduler.isShutdown()) {
            return;
        }
        // Coalesce: onClose and onError can both fire for one drop; keep a single reconnect
        // in flight so the cadence doesn't double up.
        if (!reconnectPending.compareAndSet(false, true)) {
            return;
        }
        // Exponential backoff (capped) so a persistently-rejected handshake does
        // not hammer the service every few seconds; reset to the base on connect.
        long delay = reconnectDelaySeconds;
        reconnectDelaySeconds = Math.min(reconnectDelaySeconds * 2, RECONNECT_MAX_SECONDS);
        try {
            scheduler.schedule(() -> {
                reconnectPending.set(false);
                // The scheduler is shared and outlives disconnect; skip a reconnect that was
                // already queued before disconnect() flipped running off.
                if (running) {
                    openSocket();
                }
            }, delay, TimeUnit.SECONDS);
        } catch (RejectedExecutionException shuttingDown) {
            reconnectPending.set(false);
        }
    }

    @Override
    public void onOpen(WebSocket webSocket) {
        this.webSocket = webSocket;
        reconnectDelaySeconds = RECONNECT_BASE_SECONDS;
        // why: a partial multi-frame message left over from a mid-stream drop must not be prepended
        // to the first message of the new connection — clear it at the connection boundary
        // (audit core-signaling#9).
        messageBuffer.setLength(0);
        log.info("Signaling connected");
        webSocket.request(1);
    }

    @Override
    public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
        if (messageBuffer.length() + data.length() > MAX_MESSAGE_CHARS) {
            log.debug("signaling message exceeded " + MAX_MESSAGE_CHARS
                    + " chars; dropping it");
            messageBuffer.setLength(0);
            webSocket.request(1);
            return null;
        }
        messageBuffer.append(data);
        if (last) {
            String payload = messageBuffer.toString();
            messageBuffer.setLength(0);
            codec.dispatch(payload);
        }
        webSocket.request(1);
        return null;
    }

    @Override
    public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
        log.debug("Signaling closed (" + statusCode + "); reconnecting");
        scheduleReconnect();
        return null;
    }

    @Override
    public void onError(WebSocket webSocket, Throwable error) {
        log.debug("Signaling socket error: " + error);
        scheduleReconnect();
    }
}
