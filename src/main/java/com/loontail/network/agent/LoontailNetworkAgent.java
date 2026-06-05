package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.hooks.Hooks;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;
import com.loontail.network.agent.minecraft.hooks.LoontailHooks;
import com.loontail.network.agent.minecraft.MappingProvider;
import com.loontail.network.agent.minecraft.MappingTable;
import com.loontail.network.agent.minecraft.MinecraftBridge;
import com.loontail.network.agent.minecraft.hooks.ScreenTransformer;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.VersionProfiles;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.ui.NoopNetworkUi;
import com.loontail.network.core.BackgroundExecutor;
import com.loontail.network.core.NetworkConfig;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.join.JoinService;
import com.loontail.network.core.presence.PresenceService;
import com.loontail.network.core.relay.RelayManager;
import com.loontail.network.core.session.NetworkSessionManager;

import java.lang.instrument.Instrumentation;
import java.net.http.HttpClient;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Java Agent entry point for the Loontail Minecraft Network.
 *
 * <pre>-javaagent:/path/to/loontail-minecraft-network-agent.jar</pre>
 *
 * <p>The UI is embedded <em>inside</em> Minecraft: the agent instruments the game's
 * {@code Screen} (and {@code Minecraft}) classes to draw the immediate-mode network
 * overlay onto the title/pause menus — the same in-game UX as the old Fabric mod.
 * There is no external window. Which classes/methods to touch is
 * decided per Minecraft version by a {@link VersionProfile}; if no profile fits the
 * running version, or the mappings/instrumentation can't be set up, the UI is
 * disabled and a warning is logged (a logging-only {@link NoopNetworkUi}), never a
 * window.
 *
 * <p>{@code premain} registers the transformer synchronously (before Minecraft's
 * {@code Screen} loads), then starts the network on a background thread. Any failure
 * is caught; Minecraft always continues.
 */
public final class LoontailNetworkAgent {

    private static volatile boolean started;

    private LoontailNetworkAgent() {
    }

    /**
     * Standard {@code -javaagent} entry point (runs before Minecraft's main). This is the
     * only supported attach mode: the {@code ScreenTransformer} is registered with
     * {@code canRetransform=false}, so it must be installed before Minecraft's {@code Screen}
     * classes load. Late dynamic attach ({@code agentmain}) is intentionally unsupported —
     * it would install nothing on already-loaded classes — so there is no {@code agentmain}.
     */
    public static void premain(String agentArgs, Instrumentation instrumentation) {
        start(agentArgs, instrumentation);
    }

    private static synchronized void start(String agentArgs, Instrumentation instrumentation) {
        if (started) {
            return;
        }
        started = true;
        try {
            AgentSettings settings = AgentSettings.from(PropertySource.SYSTEM, AgentArgs.parse(agentArgs));
            AgentLog.configureDebug(settings.debug());
            Lang.configure(settings.lang());
            AgentLog.AGENT.info("Loontail Minecraft Network agent " + settings.version()
                    + " starting (premain)");

            // Read the launch session once here and thread it through setup and bootstrap, so
            // sun.java.command is tokenised a single time rather than on every bootstrap backoff
            // (audit agent-config).
            LaunchContext context = LaunchContext.read();

            // Set the UI up synchronously so the Screen transformer is registered
            // before Minecraft loads its Screen class.
            Setup setup = setupUi(settings, instrumentation, context);

            Thread init = new Thread(() -> bootstrapNetwork(settings, setup, context),
                    "loontail-agent-init");
            init.setDaemon(true);
            init.start();
        } catch (Throwable failure) {
            AgentLog.AGENT.error("agent failed to start (Minecraft will continue normally)", failure);
        }
    }

    /** The UI surface plus the (optional) Minecraft bridge it was built with. */
    private record Setup(NetworkUi ui, MinecraftBridge bridge) {
    }

    /** Build the in-game UI, or fall back to logging-only (never a window). */
    private static Setup setupUi(AgentSettings settings, Instrumentation instrumentation,
                                 LaunchContext context) {
        if (settings.headless()) {
            AgentLog.AGENT.info("Headless mode requested — in-game UI disabled (logging only)");
            return disabled();
        }
        if (instrumentation == null) {
            AgentLog.AGENT.warn("No instrumentation available — in-game UI disabled");
            return disabled();
        }
        try {
            String version = context.minecraftVersion();
            String gameDir = context.gameDir();
            if (version == null || gameDir == null) {
                AgentLog.AGENT.warn("Could not determine Minecraft version/gameDir — in-game UI disabled");
                return disabled();
            }
            McVersion mcVersion = McVersion.parse(version);
            if (!mcVersion.isRecognised()) {
                AgentLog.VERSION.warn("Unrecognised Minecraft version '" + version
                        + "' — assuming newest; a new version profile may be needed");
            }
            VersionProfile profile = VersionProfiles.select(mcVersion);
            if (profile == null) {
                AgentLog.AGENT.warn("No version profile supports Minecraft " + version
                        + " — in-game UI disabled (hosting/joining still work, logged only)");
                return disabled();
            }
            MappingProvider.Loaded loaded =
                    MappingProvider.load(Path.of(gameDir), version, profile.mappedClasses());
            if (!loaded.usable()) {
                return disabled();
            }
            MappingTable mappings = loaded.table();
            instrumentation.addTransformer(
                    new ScreenTransformer(Hooks.targets(mappings, profile.hooks())), false);
            MinecraftBridge bridge = new MinecraftBridge(profile, mappings);
            NetworkOverlay overlay = new NetworkOverlay(bridge);
            // Bridge-init is owned by the hook dispatcher: it binds at the first render-enter using
            // Minecraft's own loader, so the overlay no longer drives tryInit from the render frame.
            LoontailHooks.install(overlay, bridge);
            AgentLog.AGENT.info("In-game UI enabled via " + profile.id()
                    + " (Minecraft Screen instrumentation registered)");
            return new Setup(overlay, bridge);
        } catch (Throwable failure) {
            AgentLog.AGENT.warn("Could not set up the in-game UI — disabling it (no window will be shown)",
                    failure);
            return disabled();
        }
    }

    private static Setup disabled() {
        return new Setup(new NoopNetworkUi(), null);
    }

    /**
     * The single composition root: builds the whole network graph by constructor injection —
     * the one shared {@link HttpClient}, the one {@code loontail-scheduler}, the
     * {@link BackgroundExecutor}, and the core services — owns the shared resources here, and
     * hands the wired {@link AgentRuntime} to the orchestrator (ADR-0010). No collaborator
     * below this root constructs a cross-layer dependency.
     */
    private static void bootstrapNetwork(AgentSettings settings, Setup setup, LaunchContext context) {
        try {
            NetworkConfig config = settings.networkConfig();
            AgentLog.AGENT.info("Service URL: " + config.httpBaseUrl());
            AgentRuntime runtime = buildRuntime(settings);
            ExecutorService background = backgroundExecutor();
            AgentClient client =
                    new AgentClient(runtime, background::execute, setup.ui(), setup.bridge(), context);
            Lifecycle lifecycle = new Lifecycle(client::attemptBootstrap,
                    teardownSteps(runtime, client, background),
                    Runtime.getRuntime()::addShutdownHook);
            client.attachLifecycle(lifecycle);
            lifecycle.start();
            AgentLog.AGENT.info("Loontail Minecraft Network agent ready");
        } catch (Throwable failure) {
            AgentLog.AGENT.error("agent initialization failed (Minecraft will continue normally)", failure);
        }
    }

    /**
     * The ordered graceful-teardown the shutdown hook runs: close the hosted world, close all
     * relays, stop presence and shut the shared scheduler down two-phase, disconnect signaling,
     * then shut the background executor down two-phase. Never {@link System#exit} (ADR-0008).
     */
    private static List<Runnable> teardownSteps(AgentRuntime runtime, AgentClient client,
                                                ExecutorService background) {
        return List.of(
                () -> {
                    if (runtime.presence().isHostingWorld()) {
                        runtime.presence().closeWorld();
                    }
                },
                () -> runtime.relay().closeAll(),
                () -> {
                    runtime.presence().shutdown();
                    Lifecycle.shutdownGracefully(runtime.scheduler());
                },
                () -> client.signaling().disconnect(),
                () -> Lifecycle.shutdownGracefully(background));
    }

    private static AgentRuntime buildRuntime(AgentSettings settings) {
        NetworkConfig config = settings.networkConfig();
        // The single shared HTTP client (one NIO selector + executor) and the single shared
        // scheduler are owned here at the composition root and injected into every service that
        // needs them, so no service builds its own (ADR-0008).
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "loontail-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        NetworkSessionManager session = new NetworkSessionManager();
        NetworkApiClient api = new NetworkApiClient(config.httpBaseUrl(), session::token, httpClient);
        PresenceService presence = new PresenceService(api, session, AgentLog.NETWORK, scheduler);
        RelayManager relay = new RelayManager(
                config.wsBaseUrl(), session::token, presence::lanPort, AgentLog.RELAY, httpClient);
        JoinService join = new JoinService(api, relay);
        return new AgentRuntime(settings, httpClient, scheduler, session, api, presence, relay, join);
    }

    private static ExecutorService backgroundExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "loontail-core");
            thread.setDaemon(true);
            return thread;
        });
    }
}
