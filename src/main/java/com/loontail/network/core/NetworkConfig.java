package com.loontail.network.core;

/**
 * Connection configuration for the network service.
 *
 * <p>The HTTP base URL drives the REST API; the WebSocket base URL is derived
 * from it ({@code http→ws}, {@code https→wss}) and used for signaling and
 * relay. The launcher may later inject a production URL here (see README).
 */
public final class NetworkConfig {

    public static final String DEFAULT_BASE_URL = "http://localhost:8080";
    public static final boolean DEFAULT_AUTO_OPEN_TO_LAN = true;
    public static final boolean DEFAULT_OPEN_TO_LAN_ALLOW_COMMANDS = false;

    private final String httpBaseUrl;
    private final String wsBaseUrl;
    private final String modVersion;
    private final boolean autoOpenToLan;
    private final boolean openToLanAllowCommands;

    public NetworkConfig(String httpBaseUrl, String modVersion,
                         boolean autoOpenToLan, boolean openToLanAllowCommands) {
        this.httpBaseUrl = normalizeBaseUrl(httpBaseUrl);
        this.wsBaseUrl = deriveWebSocketUrl(this.httpBaseUrl);
        this.modVersion = modVersion;
        this.autoOpenToLan = autoOpenToLan;
        this.openToLanAllowCommands = openToLanAllowCommands;
    }

    public String httpBaseUrl() {
        return httpBaseUrl;
    }

    public String wsBaseUrl() {
        return wsBaseUrl;
    }

    public String modVersion() {
        return modVersion;
    }

    /** When true, singleplayer worlds are published to LAN automatically. */
    public boolean autoOpenToLan() {
        return autoOpenToLan;
    }

    /** Whether the auto-published LAN world allows commands (cheats). */
    public boolean openToLanAllowCommands() {
        return openToLanAllowCommands;
    }

    /**
     * Validate and normalize the service base URL once. A null/blank URL, or one that is
     * not an absolute {@code http(s)} URL with a host, falls back to {@link #DEFAULT_BASE_URL}
     * (with a logged warning) — otherwise a bad scheme would silently derive an invalid ws URL.
     */
    private static String normalizeBaseUrl(String url) {
        if (url == null || url.isBlank()) {
            return DEFAULT_BASE_URL;
        }
        String trimmed = url.trim();
        boolean http = trimmed.startsWith("http://");
        boolean https = trimmed.startsWith("https://");
        String host = http ? trimmed.substring("http://".length())
                : https ? trimmed.substring("https://".length()) : "";
        if ((!http && !https) || host.isBlank() || host.equals("/")) {
            System.getLogger("loontail.network").log(System.Logger.Level.WARNING,
                    "Ignoring invalid service URL '" + trimmed + "'; using " + DEFAULT_BASE_URL);
            return DEFAULT_BASE_URL;
        }
        return trimmed.endsWith("/") ? trimmed.substring(0, trimmed.length() - 1) : trimmed;
    }

    private static String deriveWebSocketUrl(String httpUrl) {
        if (httpUrl.startsWith("https://")) {
            return "wss://" + httpUrl.substring("https://".length());
        }
        if (httpUrl.startsWith("http://")) {
            return "ws://" + httpUrl.substring("http://".length());
        }
        return httpUrl;
    }
}
