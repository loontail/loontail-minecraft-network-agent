package com.loontail.network.agent;

import java.util.HashMap;
import java.util.Map;

/**
 * Parses the optional {@code -javaagent:agent.jar=key=value,key2=value2} argument
 * string. These act as a convenience alternative to {@code -D} system properties
 * for the few settings the launcher may want to pass inline.
 *
 * <p>Supported keys: {@code serviceUrl}, {@code headless}, {@code debug},
 * {@code autoAdvertise}.
 */
public final class AgentArgs {

    private final Map<String, String> values;

    private AgentArgs(Map<String, String> values) {
        this.values = values;
    }

    public static AgentArgs parse(String raw) {
        Map<String, String> values = new HashMap<>();
        if (raw != null && !raw.isBlank()) {
            for (String pair : raw.split(",")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    values.put(pair.substring(0, eq).trim(), pair.substring(eq + 1).trim());
                }
            }
        }
        return new AgentArgs(values);
    }

    /** Returns the value, or {@code null} if absent/blank. */
    public String get(String key) {
        String value = values.get(key);
        return (value == null || value.isBlank()) ? null : value;
    }

    /**
     * Promote agent args to system properties so the rest of the agent can read
     * them uniformly through {@link AgentConfig}. Never overwrites a property the
     * user already set on the command line.
     */
    public void applyAsSystemProperties() {
        promote("serviceUrl", "loontail.network.serviceUrl");
        promote("headless", "loontail.network.headless");
        promote("debug", "loontail.network.debug");
        promote("autoAdvertise", "loontail.network.autoAdvertise");
    }

    private void promote(String argKey, String propertyKey) {
        String value = get(argKey);
        if (value != null && System.getProperty(propertyKey) == null) {
            System.setProperty(propertyKey, value);
        }
    }
}
