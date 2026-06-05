package com.loontail.network.agent;

import com.loontail.network.core.NetworkConfig;

import java.util.Locale;

/**
 * The agent's whole configuration, resolved <strong>once</strong> from an injectable
 * {@link PropertySource} (default {@link PropertySource#SYSTEM}) plus the optional inline
 * {@link AgentArgs}. This replaces the previous four-place split-brain (config, args, logger,
 * and {@link Lang} each read JVM globals independently with an inconsistent key set) with one
 * immutable, type-safe object the composition root builds and the logger/{@code Lang}/
 * orchestrator read from (ADR-0025).
 *
 * <p><strong>Precedence</strong> per setting is <em>system property &gt; inline agent arg
 * &gt; environment &gt; built-in default</em> — identical to the prior behavior, except the
 * {@code devMode} gap is fixed: {@code devMode} is now resolved from an inline agent arg
 * exactly like {@code serviceUrl}/{@code headless}/{@code debug}/{@code autoAdvertise}
 * (previously the inline-arg promotion skipped it, so {@code devMode} was settable only via
 * {@code -Dloontail.network.devMode} — a silent asymmetry). Only {@code serviceUrl} has an
 * environment fallback ({@code LOONTAIL_NETWORK_SERVICE_URL}), matching the old reader.
 *
 * <p>The HTTP base URL drives the REST API; the WebSocket URL is derived from it
 * ({@code http→ws}/{@code https→wss}) by {@link NetworkConfig}, which is built here so the
 * single derivation point is reused.
 */
public final class AgentSettings {

    private static final String DEFAULT_VERSION = "0.0.0";

    private final NetworkConfig networkConfig;
    private final boolean headless;
    private final boolean devMode;
    private final boolean debug;
    private final String lang;
    private final String version;

    private AgentSettings(NetworkConfig networkConfig, boolean headless, boolean devMode,
                          boolean debug, String lang, String version) {
        this.networkConfig = networkConfig;
        this.headless = headless;
        this.devMode = devMode;
        this.debug = debug;
        this.lang = lang;
        this.version = version;
    }

    /** Build from the live JVM with no inline agent args. */
    public static AgentSettings fromSystem() {
        return from(PropertySource.SYSTEM, AgentArgs.parse(null));
    }

    /** Build from the given source and inline agent args (the production composition root path). */
    public static AgentSettings from(PropertySource source, AgentArgs args) {
        String serviceUrl = firstNonNull(
                source.get("loontail.network.serviceUrl"),
                args.get("serviceUrl"),
                source.get("LOONTAIL_NETWORK_SERVICE_URL"),
                NetworkConfig.DEFAULT_BASE_URL);

        boolean autoAdvertise = bool(
                firstNonNull(source.get("loontail.network.autoAdvertise"), args.get("autoAdvertise")),
                NetworkConfig.DEFAULT_AUTO_OPEN_TO_LAN);
        boolean headless = bool(
                firstNonNull(source.get("loontail.network.headless"), args.get("headless")),
                false);
        boolean devMode = bool(
                firstNonNull(source.get("loontail.network.devMode"), args.get("devMode")),
                false);
        boolean debug = bool(
                firstNonNull(source.get("loontail.network.debug"), args.get("debug")),
                false);

        String lang = firstNonNull(source.get("loontail.network.lang"), args.get("lang"),
                Locale.getDefault().getLanguage());
        String version = resolveVersion(firstNonNull(
                source.get("loontail.network.agentVersion"), args.get("agentVersion")));

        // openToLanAllowCommands is not applicable to the agent (the player opens their world
        // to LAN themselves), so it keeps the core default.
        NetworkConfig networkConfig = new NetworkConfig(serviceUrl, version, autoAdvertise,
                NetworkConfig.DEFAULT_OPEN_TO_LAN_ALLOW_COMMANDS);
        return new AgentSettings(networkConfig, headless, devMode, debug,
                lang.toLowerCase(Locale.ROOT), version);
    }

    /** The core connection config (validated base URL + derived ws URL + version). */
    public NetworkConfig networkConfig() {
        return networkConfig;
    }

    public String serviceUrl() {
        return networkConfig.httpBaseUrl();
    }

    /** When true, skip instrumentation and never draw the in-game UI (logging only). */
    public boolean headless() {
        return headless;
    }

    /**
     * Development mode. When {@code true} the host's auto-opened LAN world runs in
     * <strong>offline</strong> mode so offline test accounts can join. Default {@code false}:
     * production builds host in online mode so only authenticated accounts can connect.
     */
    public boolean devMode() {
        return devMode;
    }

    /** When true, DEBUG-level log lines are emitted. */
    public boolean debug() {
        return debug;
    }

    /** The two-letter language code for the overlay (lowercased). */
    public String lang() {
        return lang;
    }

    /** The agent version (jar implementation version, override, or {@code 0.0.0}). */
    public String version() {
        return version;
    }

    private static String resolveVersion(String override) {
        Package pkg = AgentSettings.class.getPackage();
        String implementation = pkg != null ? pkg.getImplementationVersion() : null;
        if (implementation != null) {
            return implementation;
        }
        return override != null ? override : DEFAULT_VERSION;
    }

    private static boolean bool(String value, boolean fallback) {
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    private static String firstNonNull(String... values) {
        for (String value : values) {
            if (value != null) {
                return value;
            }
        }
        return null;
    }
}
