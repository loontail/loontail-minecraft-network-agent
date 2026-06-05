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
 *
 * <p>The output sink and the debug gate are <em>instance</em> state, defaulting to
 * {@link System#out}/{@link System#err} and the {@code loontail.network.debug} property so
 * behavior is identical until the composition root injects the resolved {@link AgentSettings}
 * debug flag via {@link #configureDebug(boolean)} (ADR-0025). The 8 static categories stay the
 * production defaults; the {@code [LoontailNetwork] HH:mm:ss LEVEL [category] message} format
 * and all call sites are unchanged.
 */
public final class AgentLog implements Log {

    private static final String PREFIX = "[LoontailNetwork] ";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final boolean DEFAULT_DEBUG =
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

    private static final AgentLog[] CATEGORIES =
            {AGENT, VERSION, HOOKS, UI, NETWORK, SESSION, RELAY, RUNTIME};

    private final String category;
    private final PrintStream out;
    private final PrintStream err;
    private volatile boolean debug;

    private AgentLog(String category) {
        this(category, System.out, System.err, DEFAULT_DEBUG);
    }

    AgentLog(String category, PrintStream out, PrintStream err, boolean debug) {
        this.category = category;
        this.out = out;
        this.err = err;
        this.debug = debug;
    }

    /**
     * Apply the resolved {@link AgentSettings} debug flag to every static category once at
     * startup. Idempotent and only narrows/widens the debug gate; the sink stays
     * {@link System#out}/{@link System#err}.
     */
    public static void configureDebug(boolean debug) {
        for (AgentLog log : CATEGORIES) {
            log.debug = debug;
        }
    }

    @Override
    public void info(String message) {
        write(out, "INFO", message, null);
    }

    public void warn(String message) {
        write(out, "WARN", message, null);
    }

    @Override
    public void warn(String message, Throwable error) {
        write(out, "WARN", message, error);
    }

    public void error(String message, Throwable error) {
        write(err, "ERROR", message, error);
    }

    @Override
    public void debug(String message) {
        if (debug) {
            write(out, "DEBUG", message, null);
        }
    }

    @Override
    public void debug(String message, Throwable error) {
        if (debug) {
            write(out, "DEBUG", message, error);
        }
    }

    private void write(PrintStream sink, String level, String message, Throwable error) {
        sink.println(PREFIX + LocalTime.now().format(TIME) + " " + level + " [" + category + "] " + message);
        if (error != null) {
            // Full stack traces only in debug; otherwise a compact throwable chain.
            if (debug) {
                error.printStackTrace(sink);
            } else {
                sink.println(PREFIX + "  cause: " + describe(error));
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
