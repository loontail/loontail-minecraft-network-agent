package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;
import com.loontail.network.core.model.Loader;

import com.loontail.network.agent.minecraft.hooks.HookBridge;
import com.loontail.network.agent.minecraft.hooks.HookDispatcher;
import com.loontail.network.agent.minecraft.hooks.Hooks;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;
import com.loontail.bridge.LoontailHooks;
import com.loontail.network.agent.minecraft.MappingProvider;
import com.loontail.network.agent.minecraft.MinecraftBridge;
import com.loontail.network.agent.minecraft.hooks.ScreenTransformer;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.profiles.VersionProfiles;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.ui.NoopNetworkUi;
import com.loontail.network.core.BackgroundExecutor;
import com.loontail.network.core.NetworkConfig;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.join.JoinService;
import com.loontail.network.core.presence.PresenceService;
import com.loontail.network.core.relay.RelayManager;
import com.loontail.network.core.session.NetworkSessionManager;
import com.loontail.network.core.signaling.SignalingClient;

import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarFile;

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
        // The hook bridge (com.loontail.bridge.*) ships ONLY as a nested jar and is NOT on the agent's
        // app/system classpath, so it must be appended to the bootstrap classloader before any
        // com.loontail.bridge class is referenced. The bootstrap loader is the shared parent of every
        // classloader (the app loader on vanilla, Knot on Fabric/Quilt, FML on NeoForge), so the
        // injected INVOKESTATIC resolves the single bootstrap-defined LoontailHooks under each loader's
        // isolated game classloader via parent delegation.
        if (instrumentation != null) {
            exposeHookBridgeToBootstrap(instrumentation);
        }
        start(agentArgs, instrumentation);
    }

    /**
     * Append the bundled {@code loontail-bridge.jar} (the {@code java.base}-only hook bridge) to the
     * bootstrap classloader. Best-effort and {@link System#out}-only, so no {@code com.loontail.bridge}
     * class loads before the bridge is on the bootstrap loader. On failure the agent degrades to
     * safe-mode when {@code LoontailHooks} later fails to resolve in {@code setupUi} — before any
     * transformer is registered, so the game is never left with a dangling, uncallable hook.
     */
    private static void exposeHookBridgeToBootstrap(Instrumentation instrumentation) {
        try (InputStream bridge =
                LoontailNetworkAgent.class.getResourceAsStream("/loontail/network/loontail-bridge.jar")) {
            if (bridge == null) {
                System.out.println("[LoontailNetwork] hook bridge jar not bundled - the in-game UI will "
                        + "be unavailable");
                return;
            }
            Path tmp = Files.createTempFile("loontail-bridge", ".jar");
            tmp.toFile().deleteOnExit();
            Files.copy(bridge, tmp, StandardCopyOption.REPLACE_EXISTING);
            instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(tmp.toFile()));
            System.out.println("[LoontailNetwork] hook bridge appended to the bootstrap classloader ("
                    + tmp + ")");
        } catch (Exception failure) {
            System.out.println("[LoontailNetwork] could not append the hook bridge to the bootstrap "
                    + "classloader: " + failure);
        }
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
            // Cache-only on the premain thread: never block the game window on an unbounded
            // mappings download (ADR-0013, audit agent-runtime#19). On a cold cache the overlay is
            // skipped this run and the mappings are prefetched on a background daemon for the next
            // launch; the warm-cache path is behavior-equivalent.
            Path gameDirPath = Path.of(gameDir);
            // The detected mod loader picks the runtime naming namespace: NeoForge runs Mojmap
            // (identity, no client.txt), vanilla uses the obfuscated client.txt table.
            Loader loader = LoaderDetector.detect();
            // The detected mod loader picks the runtime naming namespace: NeoForge runs Mojmap
            // (identity, no client.txt), Fabric/Quilt run intermediary, vanilla uses the obfuscated
            // client.txt table. All loaders are now served from this one agent jar — the hook bridge is
            // resolved from the bootstrap classloader (see premain), so the injected INVOKESTATIC links
            // under each loader's isolated game classloader.
            MappingProvider.Loaded loaded =
                    MappingProvider.loadCached(gameDirPath, version, profile.mappedClasses(), loader);
            if (!loaded.usable()) {
                MappingProvider.prefetch(gameDirPath, version, profile.mappedClasses());
                return disabled();
            }
            LoaderNaming mappings = loaded.table();
            MinecraftBridge bridge = new MinecraftBridge(profile, mappings);
            NetworkOverlay overlay = new NetworkOverlay(bridge);
            // Publish the dispatcher into the bootstrap-resident LoontailHooks BEFORE registering the
            // transformer. This forces LoontailHooks to resolve now (from the bootstrap loader); if the
            // bridge could not be appended the agent degrades to safe-mode HERE, rather than registering
            // a transformer whose injected INVOKESTATIC would later crash the game. Bridge-init is owned
            // by the dispatcher: it binds at the first render-enter using Minecraft's own loader.
            LoontailHooks.setSink(new HookDispatcher(overlay, bridge));
            // Defer Hooks.targets to the first transform: under Fabric/Quilt the intermediary names come
            // from the loader's mapping resolver, which is not usable yet at premain (it boots with the
            // game). The transformer retries until it is ready — still before Screen loads.
            instrumentation.addTransformer(
                    new ScreenTransformer(() -> Hooks.targets(mappings, profile.hooks())), false);
            AgentLog.AGENT.info("In-game UI enabled via " + profile.id() + " on " + loader.displayName()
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
            LocalIdentity identity = LocalIdentity.detect(context.minecraftVersion());
            AgentLog.AGENT.info("Local identity: Minecraft " + context.minecraftVersion()
                    + " on " + identity.loader().displayName());
            AgentRuntime runtime = buildRuntime(settings, identity);
            ExecutorService background = backgroundExecutor();
            Clock clock = Clock.systemUTC();

            // The two tick controllers carved out of the former orchestrator (ADR-0015). The join
            // controller is also the UI's data/action port (ADR-0018); the host controller owns the
            // single tick entry and reads the lifecycle's bootstrapped gate.
            JoinController join =
                    new JoinController(setup.bridge(), runtime, setup.ui(), clock, background::execute);
            AgentEventListener listener = new AgentEventListener(runtime, setup.ui(), join);
            SignalingClient signaling = new SignalingClient(
                    config.wsBaseUrl(), runtime.session()::token, listener, AgentLog.RELAY,
                    runtime.httpClient(), runtime.scheduler());

            Lifecycle[] lifecycleRef = new Lifecycle[1];
            AtomicBoolean bootstrapInProgress = new AtomicBoolean(false);
            HostController host = new HostController(setup.bridge(), runtime, setup.ui(), clock,
                    background::execute, () -> lifecycleRef[0].isBootstrapped());
            Lifecycle lifecycle = new Lifecycle(
                    () -> attemptBootstrap(lifecycleRef[0], runtime, setup.ui(), signaling, context,
                            bootstrapInProgress),
                    teardownSteps(runtime, signaling, background),
                    Runtime.getRuntime()::addShutdownHook);
            lifecycleRef[0] = lifecycle;

            // Publish the hook tick surface and wire the UI's orchestrator port (the overlay was
            // built on the premain thread before this graph existed).
            HookBridge.install(host, join);
            if (setup.ui() instanceof NetworkOverlay overlay) {
                overlay.attachPort(join);
            }
            lifecycle.start();
            AgentLog.AGENT.info("Loontail Minecraft Network agent ready");
        } catch (Throwable failure) {
            AgentLog.AGENT.error("agent initialization failed (Minecraft will continue normally)", failure);
        }
    }

    /**
     * One bootstrap attempt, driven by the {@link Lifecycle} retry loop. Reads the launch session;
     * if an identity is present, bootstraps against the service and, on success, marks the lifecycle
     * bootstrapped (which stops the loop), connects signaling and refreshes the UI. Carried here at
     * the composition root after the orchestrator was deleted (W6-T07); behavior-equivalent.
     */
    private static void attemptBootstrap(Lifecycle lifecycle, AgentRuntime runtime, NetworkUi ui,
                                         SignalingClient signaling, LaunchContext launch,
                                         AtomicBoolean bootstrapInProgress) {
        if (lifecycle.isBootstrapped() || !bootstrapInProgress.compareAndSet(false, true)) {
            return;
        }
        if (!launch.hasIdentity()) {
            bootstrapInProgress.set(false);
            return; // no usable identity in the launch args (no/invalid uuid) — nothing to bootstrap
        }
        ui.onConnecting();
        String version = launch.minecraftVersion() != null ? launch.minecraftVersion() : "unknown";
        String loader = runtime.localIdentity().loader().wireValue();
        runtime.bootstrap(launch.session(), version, loader).whenComplete((response, error) -> {
            bootstrapInProgress.set(false);
            if (error != null || response == null) {
                AgentLog.SESSION.warn("Bootstrap failed; will retry", error);
                return;
            }
            lifecycle.markBootstrapped();
            AgentLog.SESSION.info("Bootstrapped against the network service");
            signaling.connect();
            ui.onConnected(response.user().username());
            ui.toast(Lang.t("loontail.network.toast.connected"), response.user().username());
            ui.refresh();
        });
    }

    /**
     * The ordered graceful-teardown the shutdown hook runs: close the hosted world, close all
     * relays, stop presence and shut the shared scheduler down two-phase, disconnect signaling,
     * then shut the background executor down two-phase. Never {@link System#exit} (ADR-0008).
     */
    private static List<Runnable> teardownSteps(AgentRuntime runtime, SignalingClient signaling,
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
                signaling::disconnect,
                () -> Lifecycle.shutdownGracefully(background));
    }

    private static AgentRuntime buildRuntime(AgentSettings settings, LocalIdentity identity) {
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
        return new AgentRuntime(settings, httpClient, scheduler, session, api, presence, relay, join,
                identity);
    }

    private static ExecutorService backgroundExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "loontail-core");
            thread.setDaemon(true);
            return thread;
        });
    }
}
