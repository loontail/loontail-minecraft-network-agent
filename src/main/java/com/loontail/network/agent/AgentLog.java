package com.loontail.network.agent;

import com.loontail.network.core.diag.Log;

import java.io.PrintStream;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/**
 * Minimal, dependency-free logger for the agent. Lines carry a clear
 * {@code [LoontailNetwork]} prefix plus a <em>module category</em> so they are easy
 * to find and filter in the Minecraft launcher console:
 *
 * <pre>[LoontailNetwork] HH:mm:ss LEVEL [category] message</pre>
 *
 * <p>Use the per-module instances ({@link #AGENT}, {@link #UI}, {@link #NETWORK}, …)
 * rather than constructing your own: {@code AgentLog.UI.warn("…")}.
 *
 * <p><strong>Security:</strong> this logger is for lifecycle/diagnostic messages
 * only. Callers must never pass the Minecraft access token, the network session
 * token, or any auth/session secret here — those values never reach a log call site
 * by construction (see {@link LaunchSession} and the core session manager, which
 * never expose tokens), and that invariant must be preserved.
 *
 * <p>Each category instance is the production adapter for the core-owned
 * {@link Log} port (ADR-0006), so {@code net-core} services log through an
 * interface instead of importing this class.
 */
public final class AgentLog implements Log {

    private static final String PREFIX = "[LoontailNetwork] ";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final boolean DEBUG =
            Boolean.parseBoolean(System.getProperty("loontail.network.debug", "false"));

    /** Agent startup/lifecycle (premain, config, shutdown). */
    public static final AgentLog AGENT = new AgentLog("agent");
    /** Mappings loading + version profile selection. */
    public static final AgentLog VERSION = new AgentLog("version");
    /** Bytecode instrumentation + injected hooks. */
    public static final AgentLog HOOKS = new AgentLog("hooks");
    /** The in-game UI. */
    public static final AgentLog UI = new AgentLog("ui");
    /** REST/API + heartbeat + world advertising. */
    public static final AgentLog NETWORK = new AgentLog("network");
    /** Bootstrap + session lifecycle. */
    public static final AgentLog SESSION = new AgentLog("session");
    /** Relay tunnels + signaling. */
    public static final AgentLog RELAY = new AgentLog("relay");
    /** The reflective Minecraft bridge. */
    public static final AgentLog RUNTIME = new AgentLog("runtime");

    private final String category;

    private AgentLog(String category) {
        this.category = category;
    }

    @Override
    public void info(String message) {
        write(System.out, "INFO", message, null);
    }

    public void warn(String message) {
        write(System.out, "WARN", message, null);
    }

    @Override
    public void warn(String message, Throwable error) {
        write(System.out, "WARN", message, error);
    }

    public void error(String message, Throwable error) {
        write(System.err, "ERROR", message, error);
    }

    @Override
    public void debug(String message) {
        if (DEBUG) {
            write(System.out, "DEBUG", message, null);
        }
    }

    @Override
    public void debug(String message, Throwable error) {
        if (DEBUG) {
            write(System.out, "DEBUG", message, error);
        }
    }

    private void write(PrintStream out, String level, String message, Throwable error) {
        out.println(PREFIX + LocalTime.now().format(TIME) + " " + level + " [" + category + "] " + message);
        if (error != null) {
            // Print the throwable chain compactly; full stack traces only in debug.
            if (DEBUG) {
                error.printStackTrace(out);
            } else {
                out.println(PREFIX + "  cause: " + describe(error));
            }
        }
    }

    private static String describe(Throwable error) {
        StringBuilder description = new StringBuilder();
        Throwable current = error;
        int guard = 0;
        while (current != null && guard++ < 8) {
            if (description.length() > 0) {
                description.append(" <- ");
            }
            description.append(current.getClass().getSimpleName());
            if (current.getMessage() != null) {
                description.append(": ").append(current.getMessage());
            }
            current = current.getCause();
        }
        return description.toString();
    }
}
