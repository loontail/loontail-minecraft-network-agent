package com.loontail.network.agent;

import com.loontail.network.core.NetworkConfig;

/**
 * Builds the core {@link NetworkConfig} from JVM system properties (and a couple
 * of environment-variable fallbacks). This is the agent-native replacement for
 * the Fabric mod's config-file loader.
 *
 * <p>Resolution order for the service URL (first match wins):
 * <ol>
 *   <li>{@code -Dloontail.network.serviceUrl=...}</li>
 *   <li>{@code LOONTAIL_NETWORK_SERVICE_URL} environment variable</li>
 *   <li>the built-in default ({@link NetworkConfig#DEFAULT_BASE_URL})</li>
 * </ol>
 * The service URL is never hard-coded beyond the localhost dev default that the
 * Fabric mod also used; production launches pass it via the property above.
 */
public final class AgentConfig {

    private AgentConfig() {
    }

    public static NetworkConfig load() {
        String url = property("loontail.network.serviceUrl");
        if (url == null) {
            url = blankToNull(System.getenv("LOONTAIL_NETWORK_SERVICE_URL"));
        }
        if (url == null) {
            url = NetworkConfig.DEFAULT_BASE_URL;
        }

        boolean autoAdvertise = boolProperty("loontail.network.autoAdvertise",
                NetworkConfig.DEFAULT_AUTO_OPEN_TO_LAN);

        // openToLanAllowCommands is not applicable to the agent (the player opens
        // their world to LAN themselves), so it keeps the core default.
        return new NetworkConfig(url, modVersion(), autoAdvertise,
                NetworkConfig.DEFAULT_OPEN_TO_LAN_ALLOW_COMMANDS);
    }

    /** Force logging-only mode: skip instrumentation and never draw the in-game UI. */
    public static boolean headless() {
        return boolProperty("loontail.network.headless", false);
    }

    /**
     * Development mode. When {@code true} the host's auto-opened LAN world runs in
     * <strong>offline</strong> mode so offline test accounts can join. The default
     * is {@code false} — production builds host in <strong>online</strong> mode so
     * only authenticated (Yggdrasil/Microsoft) accounts can connect.
     */
    public static boolean devMode() {
        return boolProperty("loontail.network.devMode", false);
    }

    static String modVersion() {
        Package pkg = AgentConfig.class.getPackage();
        String version = pkg != null ? pkg.getImplementationVersion() : null;
        if (version == null) {
            version = property("loontail.network.agentVersion");
        }
        return version != null ? version : "0.0.0";
    }

    private static String property(String key) {
        return blankToNull(System.getProperty(key));
    }

    private static boolean boolProperty(String key, boolean fallback) {
        String value = property(key);
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    private static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
