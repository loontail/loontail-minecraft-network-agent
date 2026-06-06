package com.loontail.network.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The base-URL normalization that drives every REST + WebSocket address: trailing-slash
 * stripping, {@code http→ws}/{@code https→wss} derivation, and the fallback to
 * {@link NetworkConfig#DEFAULT_BASE_URL} for null/blank or non-absolute-http(s) URLs (so a
 * bad scheme can't silently produce an invalid ws URL).
 */
class NetworkConfigTest {

    @Test
    void normalizesBaseUrlAndDerivesWebSocketScheme() {
        NetworkConfig http = cfg("http://h:8080/");
        assertEquals("http://h:8080", http.httpBaseUrl(), "trailing slash stripped");
        assertEquals("ws://h:8080", http.wsBaseUrl(), "http -> ws");

        NetworkConfig https = cfg("https://h");
        assertEquals("https://h", https.httpBaseUrl(), "https kept");
        assertEquals("wss://h", https.wsBaseUrl(), "https -> wss");

        assertEquals(NetworkConfig.DEFAULT_BASE_URL, cfg(null).httpBaseUrl(), "null -> default");
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, cfg("   ").httpBaseUrl(), "blank -> default");
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, cfg("ftp://x").httpBaseUrl(), "non-http(s) -> default");
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, cfg("host:8080").httpBaseUrl(), "schemeless -> default");
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, cfg("http://").httpBaseUrl(), "no host -> default");

        // The fallback default still derives a valid ws URL.
        assertTrue(cfg("bad").wsBaseUrl().startsWith("ws://"), "default derives a valid ws URL");
    }

    private static NetworkConfig cfg(String url) {
        return new NetworkConfig(url, "test", true, false);
    }
}
