package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.loontail.network.core.NetworkConfig;

import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/**
 * {@link AgentSettings} resolved entirely through a fake {@link PropertySource} (so no JVM
 * global is mutated): the property &gt; inline-arg &gt; environment &gt; default precedence, the
 * {@code http→ws}/{@code https→wss} derivation reused from {@link NetworkConfig}, and the
 * fixed {@code devMode} promotion gap (ADR-0025) — {@code devMode} is now honored from an inline
 * agent arg exactly like the other booleans, where it previously was not.
 *
 * <p>Parameterized cases use {@code @TestFactory}/{@link DynamicTest} (the repo's offline-safe
 * idiom) so each case reports independently.
 */
final class AgentSettingsTest {

    private static final String URL = "loontail.network.serviceUrl";
    private static final String URL_ENV = "LOONTAIL_NETWORK_SERVICE_URL";

    /** A fake source over an explicit map — no system property or environment is touched. */
    private static PropertySource source(Map<String, String> values) {
        return values::get;
    }

    private static AgentSettings settings(Map<String, String> source, String args) {
        return AgentSettings.from(source(source), AgentArgs.parse(args));
    }

    // --- defaults ----------------------------------------------------------

    @Test
    void emptySourceYieldsTheBuiltInDefaults() {
        AgentSettings settings = settings(Map.of(), null);
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, settings.serviceUrl(), "default service URL");
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, settings.networkConfig().httpBaseUrl());
        assertFalse(settings.headless(), "headless defaults false");
        assertFalse(settings.devMode(), "devMode defaults false");
        assertFalse(settings.debug(), "debug defaults false");
        assertTrue(settings.networkConfig().autoOpenToLan(),
                "autoAdvertise defaults to the core default (true)");
    }

    // --- serviceUrl precedence: property > arg > env > default -------------

    @TestFactory
    Stream<DynamicTest> serviceUrlPrecedence() {
        return Stream.of(
                dynamicTest("property beats arg and env", () -> assertEquals(
                        "http://from-prop:1",
                        settings(Map.of(URL, "http://from-prop:1", URL_ENV, "http://from-env:3"),
                                "serviceUrl=http://from-arg:2").serviceUrl())),
                dynamicTest("arg beats env when no property", () -> assertEquals(
                        "http://from-arg:2",
                        settings(Map.of(URL_ENV, "http://from-env:3"),
                                "serviceUrl=http://from-arg:2").serviceUrl())),
                dynamicTest("env used as the last non-default", () -> assertEquals(
                        "http://from-env:3",
                        settings(Map.of(URL_ENV, "http://from-env:3"), null).serviceUrl())),
                dynamicTest("default when nothing is set", () -> assertEquals(
                        NetworkConfig.DEFAULT_BASE_URL,
                        settings(Map.of(), null).serviceUrl())));
    }

    // --- ws derivation (reused from NetworkConfig) -------------------------

    @TestFactory
    Stream<DynamicTest> webSocketUrlDerivedFromHttp() {
        record Case(String input, String http, String ws) {
        }
        return Stream.of(
                        new Case("http://h:8080/", "http://h:8080", "ws://h:8080"),
                        new Case("https://h", "https://h", "wss://h"))
                .map(c -> dynamicTest(c.input(), () -> {
                    AgentSettings settings = settings(Map.of(URL, c.input()), null);
                    assertEquals(c.http(), settings.networkConfig().httpBaseUrl(),
                            "trailing slash stripped");
                    assertEquals(c.ws(), settings.networkConfig().wsBaseUrl(),
                            "http→ws / https→wss");
                }));
    }

    @Test
    void invalidServiceUrlFallsBackToDefaultAndStillDerivesWs() {
        AgentSettings settings = settings(Map.of(URL, "ftp://x"), null);
        assertEquals(NetworkConfig.DEFAULT_BASE_URL, settings.serviceUrl(),
                "non-http(s) scheme falls back to the default");
        assertTrue(settings.networkConfig().wsBaseUrl().startsWith("ws://"),
                "the fallback default still derives a valid ws URL");
    }

    // --- the devMode fix ---------------------------------------------------

    @TestFactory
    Stream<DynamicTest> devModeResolution() {
        return Stream.of(
                dynamicTest("property honored", () -> assertTrue(
                        settings(Map.of("loontail.network.devMode", "true"), null).devMode())),
                // The fix: the old applyAsSystemProperties() promoted serviceUrl/headless/debug/
                // autoAdvertise but NOT devMode, so an inline devMode arg was silently dropped.
                dynamicTest("inline arg honored (the fixed gap)", () -> assertTrue(
                        settings(Map.of(), "devMode=true").devMode())),
                dynamicTest("property beats inline arg", () -> assertFalse(
                        settings(Map.of("loontail.network.devMode", "false"), "devMode=true")
                                .devMode())),
                dynamicTest("defaults false", () -> assertFalse(
                        settings(Map.of(), null).devMode())));
    }

    // --- the other promoted booleans (symmetry with devMode) ---------------

    @TestFactory
    Stream<DynamicTest> booleanInlineArgsAreHonored() {
        return Stream.of(
                dynamicTest("headless=true", () -> assertTrue(
                        settings(Map.of(), "headless=true").headless())),
                dynamicTest("debug=true", () -> assertTrue(
                        settings(Map.of(), "debug=true").debug())),
                dynamicTest("autoAdvertise=false", () -> assertFalse(
                        settings(Map.of(), "autoAdvertise=false").networkConfig().autoOpenToLan())));
    }

    // --- lang ---------------------------------------------------------------

    @Test
    void langPropertyIsLowercasedAndBeatsArg() {
        AgentSettings settings = settings(Map.of("loontail.network.lang", "RU"), "lang=en");
        assertEquals("ru", settings.lang(), "lang property wins and is lowercased");
    }
}
