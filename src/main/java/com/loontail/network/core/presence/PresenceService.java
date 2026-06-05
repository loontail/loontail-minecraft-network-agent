package com.loontail.network.core.presence;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.api.NetworkApi;
import com.loontail.network.core.diag.Log;
import com.loontail.network.core.model.NetworkStatus;
import com.loontail.network.core.session.NetworkSessionManager;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Owns presence: a periodic heartbeat and the host's world-session lifecycle.
 * All network calls are async and run off the game thread.
 */
public class PresenceService {

    private static final long HEARTBEAT_INTERVAL_SECONDS = 20;
    /** Fixed per-world player cap; advertised on every openWorld so the world is
     *  always created (or healed via upsert) with the intended capacity. */
    private static final int MAX_PLAYERS_PER_WORLD = 5;

    private final NetworkApi api;
    private final NetworkSessionManager session;
    private final Log log;
    private final ScheduledExecutorService scheduler;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private volatile ScheduledFuture<?> heartbeat;
    private volatile UUID currentWorldSessionId;
    private volatile Dtos.WorldSessionDto currentWorld;
    private volatile int lanPort = -1;
    private volatile boolean joinable;

    public PresenceService(NetworkApi api, NetworkSessionManager session, Log log,
                           ScheduledExecutorService scheduler) {
        this.api = api;
        this.session = session;
        this.log = log;
        this.scheduler = scheduler;
    }

    /**
     * Begin the periodic heartbeat. Single-shot: a repeat call is a no-op, so a re-run bootstrap
     * cannot stack duplicate heartbeat schedules (audit core-root#16).
     */
    public void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        heartbeat = scheduler.scheduleAtFixedRate(this::sendHeartbeat,
                HEARTBEAT_INTERVAL_SECONDS, HEARTBEAT_INTERVAL_SECONDS, TimeUnit.SECONDS);
    }

    public void shutdown() {
        // The scheduler is shared and centrally owned; cancel only this service's heartbeat
        // rather than shutting the shared scheduler down.
        ScheduledFuture<?> task = heartbeat;
        if (task != null) {
            task.cancel(false);
        }
    }

    private void sendHeartbeat() {
        if (!session.isAuthenticated()) {
            return;
        }
        api.heartbeat().exceptionally(error -> {
            log.debug("heartbeat failed", error);
            return null;
        });
    }

    /**
     * Open a world session for the host's local (LAN) world and advertise it.
     *
     * @param joinable {@code true} for free join, {@code false} for approval-only
     * @param lanPort  the LAN port the integrated server is listening on
     */
    public CompletableFuture<UUID> openWorld(boolean joinable, int lanPort) {
        this.lanPort = lanPort;
        this.joinable = joinable;
        NetworkStatus status = statusFor(joinable);
        return api.createWorldSession(MAX_PLAYERS_PER_WORLD).thenCompose(world -> {
            currentWorldSessionId = world.id();
            currentWorld = world;
            return api.setStatus(status, world.id()).thenApply(ignored -> world.id());
        });
    }

    /**
     * Update the open world's network settings (capacity and/or invite policy).
     * No-op when not hosting. Updates the cached session on success.
     */
    public CompletableFuture<Dtos.WorldSessionDto> updateWorldSettings(Integer maxPlayers, String invitePolicy) {
        UUID worldId = currentWorldSessionId;
        if (worldId == null || !session.isAuthenticated()) {
            return CompletableFuture.completedFuture(currentWorld);
        }
        return api.updateWorldSession(worldId, maxPlayers, null, invitePolicy)
                .thenApply(world -> {
                    currentWorld = world;
                    return world;
                });
    }

    public Dtos.WorldSessionDto currentWorld() {
        return currentWorld;
    }

    /** Toggle the open world between joinable and approval-only. */
    public void setJoinable(boolean joinable) {
        this.joinable = joinable;
        UUID worldId = currentWorldSessionId;
        if (worldId == null || !session.isAuthenticated()) {
            return;
        }
        api.setStatus(statusFor(joinable), worldId).exceptionally(logFailure("setStatus world"));
    }

    /** Close the host's world session and return to online. */
    public void closeWorld() {
        UUID worldId = currentWorldSessionId;
        currentWorldSessionId = null;
        currentWorld = null;
        lanPort = -1;
        joinable = false;
        if (worldId != null && session.isAuthenticated()) {
            api.closeWorldSession(worldId).exceptionally(logFailure("closeWorldSession"));
        }
    }

    public UUID currentWorldSessionId() {
        return currentWorldSessionId;
    }

    public boolean isHostingWorld() {
        return currentWorldSessionId != null;
    }

    public boolean isJoinable() {
        return joinable;
    }

    public int lanPort() {
        return lanPort;
    }

    private static NetworkStatus statusFor(boolean joinable) {
        return joinable ? NetworkStatus.JOINABLE : NetworkStatus.IN_WORLD;
    }

    private <T> java.util.function.Function<Throwable, T> logFailure(String what) {
        return error -> {
            log.debug("presence call failed: " + what, error);
            return null;
        };
    }
}
