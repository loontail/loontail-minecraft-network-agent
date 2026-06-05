package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.MinecraftBridge;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.core.LoontailNetwork;
import com.loontail.network.core.MainThreadExecutor;
import com.loontail.network.core.NetworkConfig;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.signaling.SignalingClient;

import java.util.UUID;

/**
 * The agent-native orchestrator — the equivalent of the mod's
 * {@code LoontailNetworkClient}. It wires the core network into the agent
 * lifecycle: bootstraps against the service as soon as the launch session is
 * readable, connects signaling, auto-opens the singleplayer world to LAN and
 * advertises it (driven by the {@code Minecraft.tick()} hook, exactly like the
 * mod's client tick), opens guest tunnels for joins, and tears relays down when the
 * world closes.
 *
 * <p>Unlike the Fabric client it never deadlocks on the render thread, so guest
 * tunnels can be opened immediately; the player auto-connects to the loopback
 * address the relay surfaces.
 */
public final class AgentClient {

    private static volatile AgentClient instance;

    // After the deferred Direct Connect is issued, how many ticks to wait for the
    // player to actually enter the friend's world before treating the join as
    // failed and clearing the "joined" state (~30s at 20 tps).
    private static final int JOIN_GRACE_TICKS = 600;

    private final AgentSettings settings;
    private final NetworkConfig config;
    private final LoontailNetwork network;
    private final NetworkUi ui;
    private final MinecraftBridge bridge;
    private final SignalingClient signaling;
    private final MainThreadExecutor background;

    private volatile boolean running;
    private volatile boolean bootstrapped;
    private volatile boolean bootstrapInProgress;

    private volatile int advertisedLanPort = -1;
    private volatile boolean autoLanAttempted;
    private volatile UUID joinedWorldSessionId;
    private volatile boolean joinedWorldAllowsFoF;
    private volatile String pendingConnectAddress;
    private boolean enteredJoinedWorld;
    private boolean leaveScheduled; // render-thread-confined (onClientTick only)
    private int tickFailureStreak; // render-thread-confined (onClientTick only)
    private int joinGraceTicks; // render-thread-confined (onClientTick only)

    public AgentClient(AgentSettings settings, MainThreadExecutor background, NetworkUi ui,
                       MinecraftBridge bridge) {
        this.settings = settings;
        this.config = settings.networkConfig();
        this.ui = ui;
        this.bridge = bridge;
        this.background = background;
        this.network = LoontailNetwork.init(config, background, AgentLog.NETWORK, AgentLog.RELAY);
        AgentEventListener listener = new AgentEventListener(network, ui, this);
        this.signaling = new SignalingClient(
                config.wsBaseUrl(), network.session()::token, listener, AgentLog.RELAY,
                network.httpClient(), network.scheduler());
        instance = this;
    }

    public static AgentClient get() {
        return instance;
    }

    public LoontailNetwork network() {
        return network;
    }

    // --- Lifecycle ---------------------------------------------------------

    public void start() {
        running = true;
        Thread bootstrap = new Thread(this::bootstrapLoop, "loontail-bootstrap");
        bootstrap.setDaemon(true);
        bootstrap.start();
        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "loontail-shutdown"));
    }

    private void bootstrapLoop() {
        int attempts = 0;
        while (running && !bootstrapped) {
            try {
                attemptBootstrap();
            } catch (RuntimeException failure) {
                AgentLog.SESSION.warn("bootstrap attempt threw", failure);
            }
            // Exponential backoff (5s → 40s) so a permanently-unreachable service
            // does not spam the log every few seconds.
            sleep(backoffMillis(++attempts));
        }
    }

    private static long backoffMillis(int attempts) {
        return Math.min(40_000L, 5_000L * (1L << Math.min(attempts - 1, 3)));
    }

    private void attemptBootstrap() {
        if (bootstrapped || bootstrapInProgress) {
            return;
        }
        LaunchSession.Result launch = LaunchSession.read();
        if (!launch.hasIdentity()) {
            return; // session not available yet (still on the launcher/handshake)
        }
        bootstrapInProgress = true;
        ui.onConnecting();
        String version = launch.minecraftVersion() != null ? launch.minecraftVersion() : "unknown";
        network.bootstrap(launch.session(), version, "agent").whenComplete((response, error) -> {
            bootstrapInProgress = false;
            if (error != null || response == null) {
                AgentLog.SESSION.warn("Bootstrap failed; will retry", error);
                return;
            }
            bootstrapped = true;
            AgentLog.SESSION.info("Bootstrapped against the network service");
            signaling.connect();
            ui.onConnected(response.user().username());
            ui.toast(Lang.t("loontail.network.toast.connected"), response.user().username());
            ui.refresh();
        });
    }

    private void shutdown() {
        running = false;
        try {
            if (network.presence().isHostingWorld()) {
                network.presence().closeWorld();
            }
            network.relay().closeAll();
            network.presence().shutdown();
            signaling.disconnect();
        } catch (RuntimeException failure) {
            AgentLog.SESSION.debug("shutdown cleanup error: " + failure);
        }
    }

    // --- Hosting (driven by Minecraft.tick, 1:1 with the mod's client tick) -

    /**
     * Runs every client tick. Auto-opens the singleplayer world to LAN (so a world
     * loads in LAN mode by default), advertises it on the network, and closes the
     * world session when LAN play ends. All Minecraft access is reflective and
     * guarded; a failure disables hosting, never crashes the game.
     */
    public void onClientTick() {
        if (bridge == null || !bridge.isReady() || !bridge.supports(Capability.WORLD_HOSTING)) {
            return;
        }
        try {
            Object client = bridge.minecraft();
            autoConnectIfPending(client);
            updateJoinedWorldState(client);

            Object server = bridge.singleplayerServer(client);
            if (server == null) {
                autoLanAttempted = false;
            } else {
                autoOpenToLan(server, client);
            }

            if (bootstrapped) {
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

    /**
     * Deferred auto Direct-Connect: connect to a friend's world only once the player
     * is at the menu. Connecting from inside one's own world deadlocks the
     * integrated-server teardown, exactly as the mod noted.
     */
    private void autoConnectIfPending(Object client) throws Exception {
        String address = pendingConnectAddress;
        if (address == null || !bridge.supports(Capability.AUTO_JOIN)) {
            return;
        }
        if (bridge.inWorld(client)) {
            // Can't Direct Connect from inside a world (the disconnect teardown spin-wait
            // deadlocks if run nested in the tick). Save + leave to the menu first, scheduled
            // on the BACKGROUND thread so Minecraft.execute enqueues it to run as the outermost
            // render-loop frame (like vanilla "Save and Quit"); the connect then fires next tick
            // at the menu. Done once per pending join.
            if (!leaveScheduled) {
                leaveScheduled = true;
                AgentLog.NETWORK.info("Saving and leaving your world to join a friend…");
                ui.toast(Lang.t("loontail.network.toast.leave_to_join"),
                        Lang.t("loontail.network.toast.leave_to_join.body"));
                background.execute(bridge::requestLeaveWithSave);
            }
            return;
        }
        leaveScheduled = false;
        pendingConnectAddress = null;
        joinGraceTicks = JOIN_GRACE_TICKS;
        AgentLog.NETWORK.info("Connecting to friend's world via " + address);
        bridge.connectToServer(address);
    }

    /**
     * Clear the joined-world state once the guest has actually entered a friend's
     * world and then left it (back at the menu), so the friend shows a Join button
     * again. We wait for the player to enter first so the connecting transition (no
     * level yet) isn't mistaken for leaving.
     */
    private void updateJoinedWorldState(Object client) throws Exception {
        if (joinedWorldSessionId == null) {
            enteredJoinedWorld = false;
            return;
        }
        // The connect is still deferred: the player is in their OWN world, waiting to
        // leave it. That world must NOT be mistaken for the friend's world — otherwise
        // reaching the menu would tear the guest tunnel down before the Direct Connect
        // can use it (the connection would be refused).
        if (pendingConnectAddress != null) {
            return;
        }
        if (bridge.inWorld(client)) {
            enteredJoinedWorld = true;
            return;
        }
        if (enteredJoinedWorld) {
            // Entered the friend's world and now left it → tear the join down.
            clearJoinedWorld();
        } else if (joinGraceTicks > 0 && --joinGraceTicks == 0) {
            // The Direct Connect was issued but never produced a world within the grace
            // window — it failed (host left, ticket expired, refused). Stop showing the
            // player as joined instead of leaving the state stuck "in world".
            AgentLog.NETWORK.warn("Join did not connect within grace; clearing join state");
            ui.toast(Lang.t("loontail.network.toast.join_failed"),
                    Lang.t("loontail.network.toast.join_failed.body"));
            clearJoinedWorld();
        }
    }

    /** Drop the joined-world state and close the guest tunnel (shared by leave + failure). */
    private void clearJoinedWorld() {
        joinedWorldSessionId = null;
        joinedWorldAllowsFoF = false;
        enteredJoinedWorld = false;
        leaveScheduled = false;
        joinGraceTicks = 0;
        background.execute(() -> network.relay().closeGuest());
        ui.refresh();
    }

    private void autoOpenToLan(Object server, Object client) throws Exception {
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
                network.presence().openWorld(false, port).whenComplete((id, error) -> {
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
            // sockets must never block the game thread (this runs from the tick hook).
            // Only HOST bridges go with the world; an in-progress guest tunnel (the
            // player is leaving their world to join a friend) must survive.
            background.execute(() -> {
                network.presence().closeWorld();
                network.relay().closeHost();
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

    // --- Joining (guest tunnel) --------------------------------------------

    /**
     * Open a guest tunnel for a ticket and surface its loopback Direct-Connect
     * address. {@code label} is the friend/world name to show, or {@code null}.
     */
    public void requestConnect(Dtos.JoinTicketDto ticket, String label) {
        if (ticket == null) {
            return;
        }
        network.join().connectWithTicket(ticket).whenComplete((port, error) -> {
            if (error == null && port != null) {
                joinedWorldSessionId = ticket.worldSessionId();
                joinedWorldAllowsFoF = ticket.allowsFriendOfFriend();
                enteredJoinedWorld = false;
                String address = "127.0.0.1:" + port;
                AgentLog.RELAY.info("Guest tunnel ready — connecting to " + address);
                // Auto Direct-Connect (the tick hook performs it once the player is
                // at the menu, i.e. not inside their own singleplayer world).
                pendingConnectAddress = address;
                ui.showJoinReady(label != null ? label : "world", address, ticket.worldSessionId());
                ui.refresh();
            } else {
                AgentLog.RELAY.warn("Failed to open guest tunnel", error);
                ui.toastError(error);
            }
        });
    }

    public UUID joinedWorldSessionId() {
        return joinedWorldSessionId;
    }

    public boolean joinedWorldAllowsFriendInvites() {
        return joinedWorldAllowsFoF;
    }

    public void onJoinedWorldPolicyChanged(UUID worldSessionId, String invitePolicy) {
        if (worldSessionId != null && worldSessionId.equals(joinedWorldSessionId)) {
            joinedWorldAllowsFoF = "friends_of_friends".equals(invitePolicy);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
