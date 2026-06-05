package com.loontail.network.core;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.diag.Log;
import com.loontail.network.core.join.JoinService;
import com.loontail.network.core.model.MinecraftSessionData;
import com.loontail.network.core.presence.PresenceService;
import com.loontail.network.core.relay.RelayManager;
import com.loontail.network.core.session.NetworkSessionManager;

import java.util.concurrent.CompletableFuture;

/**
 * Loader-agnostic entry point that wires the core services together. The Fabric
 * layer creates the single instance, drives bootstrap, and owns the signaling
 * client (which needs a loader-specific listener for toasts/UI).
 */
public final class LoontailNetwork {

    private static volatile LoontailNetwork instance;

    private final NetworkConfig config;
    private final MainThreadExecutor mainThread;
    private final NetworkSessionManager session;
    private final NetworkApiClient api;
    private final PresenceService presence;
    private final RelayManager relay;
    private final JoinService join;

    private LoontailNetwork(NetworkConfig config, MainThreadExecutor mainThread,
                            Log presenceLog, Log relayLog) {
        this.config = config;
        this.mainThread = mainThread;
        this.session = new NetworkSessionManager();
        this.api = new NetworkApiClient(config.httpBaseUrl(), session::token);
        this.presence = new PresenceService(api, session, presenceLog);
        this.relay = new RelayManager(config.wsBaseUrl(), session::token, presence::lanPort, relayLog);
        this.join = new JoinService(api, relay);
    }

    /** Build (or rebuild) the singleton for the given configuration. */
    public static LoontailNetwork init(NetworkConfig config, MainThreadExecutor mainThread,
                                       Log presenceLog, Log relayLog) {
        LoontailNetwork created = new LoontailNetwork(config, mainThread, presenceLog, relayLog);
        instance = created;
        return created;
    }

    public static LoontailNetwork get() {
        return instance;
    }

    public static boolean isReady() {
        return instance != null && instance.session.isAuthenticated();
    }

    /**
     * Bootstrap the player against the service, store the session, and start
     * the heartbeat. Resolves with the bootstrap response.
     */
    public CompletableFuture<Dtos.BootstrapResponse> bootstrap(
            MinecraftSessionData sessionData, String minecraftVersion, String loader) {
        return api.bootstrap(sessionData, minecraftVersion, config.modVersion(), loader)
                .thenApply(response -> {
                    session.apply(response);
                    presence.start();
                    return response;
                });
    }

    public NetworkConfig config() {
        return config;
    }

    public MainThreadExecutor mainThread() {
        return mainThread;
    }

    public NetworkSessionManager session() {
        return session;
    }

    public NetworkApiClient api() {
        return api;
    }

    public PresenceService presence() {
        return presence;
    }

    public RelayManager relay() {
        return relay;
    }

    public JoinService join() {
        return join;
    }
}
