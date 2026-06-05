package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.core.NetworkConfig;

import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * The host-advertise state machine carved out of the former {@code AgentClient} (ADR-0015):
 * auto-opening the singleplayer world to LAN, advertising it on the network, applying the host
 * online-mode, and retracting on close. Injected with the {@link McClient}, the {@code net-core}
 * ports (via {@link AgentRuntime}), the {@link NetworkUi}, a {@link Clock}, and the background
 * {@link Executor}.
 *
 * <p>It also owns the single per-tick entry ({@link #onClientTick(JoinController)}): the
 * {@code WORLD_HOSTING} readiness guard, the one {@code Minecraft} fetch, the failure-streak
 * logging, and the ordering of the join steps before the host steps — all on the Minecraft
 * tick thread, so the tick-confined fields below carry no synchronization. This preserves the
 * pre-split tick semantics exactly (one guard, one {@code minecraft()}, one shared streak).
 */
public final class HostController {

    private final McClient bridge;
    private final AgentRuntime runtime;
    private final AgentSettings settings;
    private final NetworkUi ui;
    private final Executor background;
    // why: the injected time source the controllers standardise on (consumed by the join grace
    // timeout in W6-T09); the host path is event-driven and does not read it yet.
    private final Clock clock;
    private final BooleanSupplier bootstrapped;

    private volatile int advertisedLanPort = -1;
    private volatile boolean autoLanAttempted;
    private int tickFailureStreak; // render-thread-confined (onClientTick only)

    public HostController(McClient bridge, AgentRuntime runtime, NetworkUi ui, Clock clock,
                          Executor background, BooleanSupplier bootstrapped) {
        this.bridge = bridge;
        this.runtime = runtime;
        this.settings = runtime.settings();
        this.ui = ui;
        this.clock = clock;
        this.background = background;
        this.bootstrapped = bootstrapped;
    }

    /**
     * Runs every client tick (the single tick entry). Drives the deferred guest connect/join
     * tracking, then auto-opens the singleplayer world to LAN (so a world loads in LAN mode by
     * default), advertises it on the network, and closes the world session when LAN play ends.
     * All Minecraft access is reflective and guarded; a failure disables hosting, never crashes
     * the game.
     */
    public void onClientTick(JoinController join) {
        if (bridge == null || !bridge.isReady() || !bridge.supports(Capability.WORLD_HOSTING)) {
            return;
        }
        try {
            Object client = bridge.minecraft();
            join.tick(client);

            Object server = bridge.singleplayerServer(client);
            if (server == null) {
                autoLanAttempted = false;
            } else {
                autoOpenToLan(server, client);
            }

            if (bootstrapped.getAsBoolean()) {
                syncWorldAdvertisement(server);
            }
            tickFailureStreak = 0;
        } catch (Throwable failure) {
            onTickFailure(failure);
        }
    }

    /**
     * Surface a per-tick failure at WARN on the first occurrence and then periodically
     * (≈ every 30s at 20 tps) so persistent host/join breakage is visible without
     * {@code debug=true}; the per-tick detail otherwise stays at DEBUG. A successful tick
     * resets the streak.
     */
    private void onTickFailure(Throwable failure) {
        if (tickFailureStreak == 0 || tickFailureStreak % 600 == 0) {
            AgentLog.NETWORK.warn("onClientTick failing (host/join features degraded): " + failure);
        } else {
            AgentLog.NETWORK.debug("onClientTick error: " + failure);
        }
        tickFailureStreak++;
    }

    private void autoOpenToLan(Object server, Object client) throws Exception {
        NetworkConfig config = runtime.config();
        if (!config.autoOpenToLan() || autoLanAttempted
                || bridge.serverIsPublished(server) || !bridge.inWorldReady(client)) {
            return;
        }
        autoLanAttempted = true;
        if (bridge.publishToLan(server, config.openToLanAllowCommands())) {
            AgentLog.NETWORK.info("Auto-opened world to LAN");
        } else {
            AgentLog.NETWORK.warn("Auto open-to-LAN failed");
            ui.toast(Lang.t("loontail.network.toast.lan_failed"),
                    Lang.t("loontail.network.toast.lan_failed.body"));
        }
    }

    /** Advertise the world on the network when LAN opens; retract when it closes. */
    private void syncWorldAdvertisement(Object server) throws Exception {
        boolean lanOpen = server != null && bridge.serverIsPublished(server);
        if (lanOpen) {
            int port = bridge.serverPort(server);
            if (port > 0 && advertisedLanPort != port) {
                advertisedLanPort = port;
                applyHostOnlineMode(server);
                runtime.presence().openWorld(false, port).whenComplete((id, error) -> {
                    if (error != null) {
                        AgentLog.NETWORK.warn("Failed to advertise world on the network", error);
                    } else {
                        AgentLog.NETWORK.info("Advertised world on the network (LAN port " + port + ")");
                        ui.hostingChanged();
                        ui.refresh();
                    }
                });
            }
        } else if (advertisedLanPort != -1) {
            advertisedLanPort = -1;
            // Tear the relay/world session down on the background thread — closing
            // sockets must never block the game thread (this runs from the tick).
            // Only HOST bridges go with the world; an in-progress guest tunnel (the
            // player is leaving their world to join a friend) must survive.
            background.execute(() -> {
                runtime.presence().closeWorld();
                runtime.relay().closeHost();
            });
            ui.hostingChanged();
            ui.refresh();
        }
    }

    /**
     * Production hosts in online-mode (only authenticated accounts can join); dev
     * mode hosts offline so offline test accounts can join.
     */
    private void applyHostOnlineMode(Object server) {
        boolean online = !settings.devMode();
        try {
            bridge.setServerOnlineMode(server, online);
            AgentLog.NETWORK.info("Hosted world online-mode = " + online
                    + (online ? "" : " (dev: offline accounts allowed)"));
        } catch (Throwable failure) {
            AgentLog.NETWORK.debug("could not set server online-mode: " + failure);
        }
    }
}
