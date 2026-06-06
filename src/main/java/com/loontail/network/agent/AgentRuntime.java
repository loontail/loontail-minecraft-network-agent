package com.loontail.network.agent;

import com.loontail.network.core.NetworkConfig;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.join.JoinService;
import com.loontail.network.core.model.MinecraftSessionData;
import com.loontail.network.core.presence.PresenceService;
import com.loontail.network.core.relay.RelayManager;
import com.loontail.network.core.session.NetworkSessionManager;

import java.net.http.HttpClient;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ScheduledExecutorService;

/**
 * The wired network graph, built once by the composition root
 * ({@link LoontailNetworkAgent#premain}) and handed to the agent orchestrator and the
 * in-game UI by constructor (ADR-0010). Immutable: it validates and stores its
 * collaborators and never constructs a cross-layer dependency itself — the root owns the
 * single shared {@link HttpClient} and {@code loontail-scheduler}
 * {@link ScheduledExecutorService} and injects them into the services below.
 *
 * <p>This replaces the former mutable-static core wiring class: the graph is now assembled
 * agent-side (so {@code net-core} keeps zero agent imports) and passed down explicitly instead
 * of reached through a global accessor.
 */
public final class AgentRuntime {

    private final AgentSettings settings;
    private final HttpClient httpClient;
    private final ScheduledExecutorService scheduler;
    private final NetworkSessionManager session;
    private final NetworkApiClient api;
    private final PresenceService presence;
    private final RelayManager relay;
    private final JoinService join;
    private final LocalIdentity localIdentity;

    public AgentRuntime(AgentSettings settings, HttpClient httpClient,
                        ScheduledExecutorService scheduler, NetworkSessionManager session,
                        NetworkApiClient api, PresenceService presence, RelayManager relay,
                        JoinService join, LocalIdentity localIdentity) {
        this.settings = Objects.requireNonNull(settings, "settings");
        this.httpClient = Objects.requireNonNull(httpClient, "httpClient");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.session = Objects.requireNonNull(session, "session");
        this.api = Objects.requireNonNull(api, "api");
        this.presence = Objects.requireNonNull(presence, "presence");
        this.relay = Objects.requireNonNull(relay, "relay");
        this.join = Objects.requireNonNull(join, "join");
        this.localIdentity = Objects.requireNonNull(localIdentity, "localIdentity");
    }

    /**
     * Bootstrap the player against the service, store the session, and start the heartbeat.
     * Resolves with the bootstrap response.
     */
    public CompletableFuture<Dtos.BootstrapResponse> bootstrap(
            MinecraftSessionData sessionData, String minecraftVersion, String loader) {
        return api.bootstrap(sessionData, minecraftVersion, config().modVersion(), loader)
                .thenApply(response -> {
                    session.apply(response);
                    presence.start();
                    return response;
                });
    }

    public AgentSettings settings() {
        return settings;
    }

    public NetworkConfig config() {
        return settings.networkConfig();
    }

    /** The single shared HTTP client, for the agent's signaling WebSocket. */
    public HttpClient httpClient() {
        return httpClient;
    }

    /** The single shared {@code loontail-scheduler}, for the agent's signaling reconnect. */
    public ScheduledExecutorService scheduler() {
        return scheduler;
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

    /** This client's own (Minecraft version, mod loader), for join/invite compatibility gating. */
    public LocalIdentity localIdentity() {
        return localIdentity;
    }
}
