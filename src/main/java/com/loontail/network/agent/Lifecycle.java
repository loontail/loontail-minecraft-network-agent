package com.loontail.network.agent;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Owns the agent's process lifecycle: the bootstrap retry loop, its daemon thread, and exactly
 * one JVM shutdown hook running the ordered graceful teardown. Carved out of the orchestrator so
 * the start/stop gating and the shutdown ordering are isolated and testable (ADR-0015).
 *
 * <p>{@code start()} and {@code stop()} are single-shot via {@link AtomicBoolean#compareAndSet}:
 * a second {@code start()} or {@code stop()} is a no-op. The teardown runs the documented order
 * (close the hosted world → close relays → stop presence and the scheduler → disconnect
 * signaling), never {@link System#exit}; each owned executor is shut down two-phase
 * (shutdown → awaitTermination → shutdownNow → awaitTermination) via {@link #shutdownGracefully}.
 */
final class Lifecycle {

    private static final long SHUTDOWN_AWAIT_SECONDS = 5;

    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final AtomicBoolean bootstrapped = new AtomicBoolean(false);
    private volatile boolean running;

    private final Runnable bootstrapAttempt;
    private final List<Runnable> teardownSteps;
    private final Consumer<Thread> shutdownHookRegistrar;

    Lifecycle(Runnable bootstrapAttempt, List<Runnable> teardownSteps,
              Consumer<Thread> shutdownHookRegistrar) {
        this.bootstrapAttempt = bootstrapAttempt;
        this.teardownSteps = List.copyOf(teardownSteps);
        this.shutdownHookRegistrar = shutdownHookRegistrar;
    }

    /** Start the bootstrap loop and register the single shutdown hook. Idempotent. */
    void start() {
        if (!started.compareAndSet(false, true)) {
            return;
        }
        running = true;
        Thread bootstrap = new Thread(this::bootstrapLoop, "loontail-bootstrap");
        bootstrap.setDaemon(true);
        bootstrap.start();
        shutdownHookRegistrar.accept(new Thread(this::stop, "loontail-shutdown"));
    }

    /** Run the ordered graceful teardown once. Idempotent and never throws to the caller. */
    void stop() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        running = false;
        for (Runnable step : teardownSteps) {
            try {
                step.run();
            } catch (RuntimeException failure) {
                AgentLog.SESSION.debug("shutdown step error: " + failure);
            }
        }
    }

    void markBootstrapped() {
        bootstrapped.set(true);
    }

    boolean isBootstrapped() {
        return bootstrapped.get();
    }

    boolean isRunning() {
        return running;
    }

    private void bootstrapLoop() {
        int attempts = 0;
        while (running && !bootstrapped.get()) {
            try {
                bootstrapAttempt.run();
            } catch (RuntimeException failure) {
                AgentLog.SESSION.warn("bootstrap attempt threw", failure);
            }
            if (!running || bootstrapped.get()) {
                return;
            }
            // Exponential backoff (5s → 40s) so a permanently-unreachable service does not
            // spam the log every few seconds.
            sleep(backoffMillis(++attempts));
        }
    }

    private static long backoffMillis(int attempts) {
        return Math.min(40_000L, 5_000L * (1L << Math.min(attempts - 1, 3)));
    }

    /**
     * Canonical two-phase shutdown of an owned executor: request shutdown, wait, then force and
     * wait again. Restores the interrupt status if interrupted while waiting.
     */
    static void shutdownGracefully(ExecutorService executor) {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(SHUTDOWN_AWAIT_SECONDS, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                executor.awaitTermination(SHUTDOWN_AWAIT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}
