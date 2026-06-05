package com.loontail.network.core.diag;

/**
 * Diagnostics seam for {@code net-core}. Core services log through an injected
 * {@code Log} instead of reaching up into the agent's {@code AgentLog}, so core
 * stays loader-agnostic and unit-testable in isolation (ARCHITECTURE-TARGET §1.1,
 * ADR-0006). An instance is already bound to one category; callers do not pass one.
 *
 * <p>The method set is exactly what core's relay/signaling/presence call sites use.
 */
public interface Log {

    void info(String message);

    void warn(String message, Throwable error);

    void debug(String message);

    void debug(String message, Throwable error);
}
