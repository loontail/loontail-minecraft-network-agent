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

import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.concurrent.Executors;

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

            // Set the UI up synchronously so the Screen transformer is registered
            // before Minecraft loads its Screen class.
            Setup setup = setupUi(settings, instrumentation);

            Thread init = new Thread(() -> bootstrapNetwork(settings, setup), "loontail-agent-init");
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
    private static Setup setupUi(AgentSettings settings, Instrumentation instrumentation) {
        if (settings.headless()) {
            AgentLog.AGENT.info("Headless mode requested — in-game UI disabled (logging only)");
            return disabled();
        }
        if (instrumentation == null) {
            AgentLog.AGENT.warn("No instrumentation available — in-game UI disabled");
            return disabled();
        }
        try {
            LaunchSession.Result launch = LaunchSession.read();
            String version = launch.minecraftVersion();
            String gameDir = launch.gameDir();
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
            LoontailHooks.setOverlay(overlay);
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

    private static void bootstrapNetwork(AgentSettings settings, Setup setup) {
        try {
            NetworkConfig config = settings.networkConfig();
            AgentLog.AGENT.info("Service URL: " + config.httpBaseUrl());
            BackgroundExecutor background = backgroundExecutor();
            AgentClient client = new AgentClient(settings, background, setup.ui(), setup.bridge());
            client.start();
            AgentLog.AGENT.info("Loontail Minecraft Network agent ready");
        } catch (Throwable failure) {
            AgentLog.AGENT.error("agent initialization failed (Minecraft will continue normally)", failure);
        }
    }

    private static BackgroundExecutor backgroundExecutor() {
        var executor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "loontail-core");
            thread.setDaemon(true);
            return thread;
        });
        return executor::execute;
    }
}
