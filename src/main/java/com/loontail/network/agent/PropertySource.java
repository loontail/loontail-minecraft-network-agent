package com.loontail.network.agent;

/**
 * The single seam through which {@link AgentSettings} reads configuration. The
 * default ({@link #SYSTEM}) reads a JVM system property first and falls back to an
 * environment variable of the same key; tests inject a fake map instead, so config
 * resolution is exercised without mutating global JVM state.
 *
 * <p>Resolution order per key is <em>property &gt; environment</em>; the
 * "&gt; default" step lives in {@link AgentSettings} (each reader supplies its own
 * fallback). Values are trimmed and blanks are treated as absent.
 */
@FunctionalInterface
public interface PropertySource {

    /** The configured value for {@code key}, or {@code null} if absent/blank. */
    String get(String key);

    /** Property-then-environment lookup against the live JVM. */
    PropertySource SYSTEM = key -> {
        String value = blankToNull(System.getProperty(key));
        return value != null ? value : blankToNull(System.getenv(key));
    };

    static String blankToNull(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }
}
