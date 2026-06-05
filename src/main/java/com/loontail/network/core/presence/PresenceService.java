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
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Owns presence: a periodic heartbeat and the host's world-session lifecycle.
 * All network calls are async and run off the game thread.
 */
public class PresenceService {

    private static final long HEARTBEAT_INTERVAL_SECONDS = 20;
    /** Fixed per-world player cap; advertised on every openWorld so the world is
     *  always created (or healed via upsert) with the intended capacity. */
    private static final int MAX_PLAYERS_PER_WORLD = 5;

    /**
     * The whole host-world state as one immutable record published atomically. {@code id}/
     * {@code world} non-null means hosting; {@code lanPort}/{@code joinable} toggle
     * independently (a fresh service is not hosting but can still be flagged joinable).
     */
    private record HostWorld(UUID id, Dtos.WorldSessionDto world, int lanPort, boolean joinable) {
        static final HostWorld NONE = new HostWorld(null, null, -1, false);
    }

    private final NetworkApi api;
    private final NetworkSessionManager session;
    private final Log log;
    private final ScheduledExecutorService scheduler;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private volatile ScheduledFuture<?> heartbeat;

    // why: the four host-world fields formed one logical state machine mutated from three
    // threads with only per-field visibility — the openWorld success callback (HttpClient
    // thread) could resurrect state a concurrent closeWorld (tick thread) had cleared
    // (audit core-session#12). One AtomicReference + a monotonic epoch fixes it: openWorld
    // captures the epoch before the async create and applies its result only if the epoch
    // still matches; closeWorld bumps the epoch and clears (ADR-0009).
    private final AtomicReference<HostWorld> hostWorld = new AtomicReference<>(HostWorld.NONE);
    private final AtomicLong epoch = new AtomicLong();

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
        long opened = epoch.get();
        NetworkStatus status = statusFor(joinable);
        return api.createWorldSession(MAX_PLAYERS_PER_WORLD).thenCompose(world -> {
            // Apply only if no closeWorld bumped the epoch since this open was issued;
            // otherwise the concurrent close won and this stale callback must no-op.
            hostWorld.updateAndGet(current ->
                    epoch.get() == opened
                            ? new HostWorld(world.id(), world, lanPort, joinable)
                            : current);
            return api.setStatus(status, world.id()).thenApply(ignored -> world.id());
        });
    }

    /**
     * Update the open world's network settings (capacity and/or invite policy).
     * No-op when not hosting. Updates the cached session on success.
     */
    public CompletableFuture<Dtos.WorldSessionDto> updateWorldSettings(Integer maxPlayers, String invitePolicy) {
        HostWorld current = hostWorld.get();
        if (current.id() == null || !session.isAuthenticated()) {
            return CompletableFuture.completedFuture(current.world());
        }
        return api.updateWorldSession(current.id(), maxPlayers, null, invitePolicy)
                .thenApply(world -> {
                    hostWorld.updateAndGet(state -> current.id().equals(state.id())
                            ? new HostWorld(state.id(), world, state.lanPort(), state.joinable())
                            : state);
                    return world;
                });
    }

    public Dtos.WorldSessionDto currentWorld() {
        return hostWorld.get().world();
    }

    /** Toggle the open world between joinable and approval-only. */
    public void setJoinable(boolean joinable) {
        HostWorld current = hostWorld.updateAndGet(state ->
                new HostWorld(state.id(), state.world(), state.lanPort(), joinable));
        if (current.id() == null || !session.isAuthenticated()) {
            return;
        }
        api.setStatus(statusFor(joinable), current.id()).exceptionally(logFailure("setStatus world"));
    }

    /** Close the host's world session and return to online. */
    public void closeWorld() {
        // Bump the epoch first so an open success callback still in flight no-ops.
        epoch.incrementAndGet();
        HostWorld previous = hostWorld.getAndSet(HostWorld.NONE);
        if (previous.id() != null && session.isAuthenticated()) {
            api.closeWorldSession(previous.id()).exceptionally(logFailure("closeWorldSession"));
        }
    }

    public UUID currentWorldSessionId() {
        return hostWorld.get().id();
    }

    public boolean isHostingWorld() {
        return hostWorld.get().id() != null;
    }

    public boolean isJoinable() {
        return hostWorld.get().joinable();
    }

    public int lanPort() {
        return hostWorld.get().lanPort();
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
