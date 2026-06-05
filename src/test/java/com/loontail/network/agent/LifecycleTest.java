package com.loontail.network.agent;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link Lifecycle}'s single-shot start/stop gates and the documented teardown order
 * (audit core-root#17, xcut-concurrency#62/#74, ADR-0015). A capturing shutdown-hook registrar
 * keeps the test from registering a real JVM hook; a recording teardown list asserts the order;
 * a fake executor verifies the canonical two-phase {@link Lifecycle#shutdownGracefully}.
 */
class LifecycleTest {

    @Test
    void startIsSingleShotAndRegistersExactlyOneHook() throws InterruptedException {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch attempted = new CountDownLatch(1);
        List<Thread> hooks = new ArrayList<>();
        Lifecycle[] box = new Lifecycle[1];
        Lifecycle lifecycle = new Lifecycle(
                () -> {
                    attempts.incrementAndGet();
                    box[0].markBootstrapped();
                    attempted.countDown();
                },
                List.of(),
                hooks::add);
        box[0] = lifecycle;

        lifecycle.start();
        lifecycle.start(); // second start must be a no-op

        assertTrue(attempted.await(2, TimeUnit.SECONDS), "the bootstrap attempt ran");
        assertEquals(1, hooks.size(), "exactly one shutdown hook is registered");
        assertEquals(1, attempts.get(), "a single bootstrap attempt marks bootstrapped and stops the loop");
        assertTrue(lifecycle.isBootstrapped(), "the loop marked bootstrapped");
    }

    @Test
    void stopRunsTeardownInOrderExactlyOnce() {
        List<String> order = new ArrayList<>();
        Lifecycle lifecycle = new Lifecycle(
                () -> {},
                List.of(
                        () -> order.add("closeWorld"),
                        () -> order.add("relay.closeAll"),
                        () -> order.add("presence+scheduler"),
                        () -> order.add("signaling.disconnect"),
                        () -> order.add("background")),
                hook -> {});

        lifecycle.stop();
        lifecycle.stop(); // second stop must not re-run the teardown

        assertEquals(
                List.of("closeWorld", "relay.closeAll", "presence+scheduler",
                        "signaling.disconnect", "background"),
                order,
                "teardown runs the documented order exactly once");
        assertFalse(lifecycle.isRunning(), "stop clears the running flag");
    }

    @Test
    void stopSwallowsAStepFailureAndStillRunsLaterSteps() {
        List<String> order = new ArrayList<>();
        Lifecycle lifecycle = new Lifecycle(
                () -> {},
                List.of(
                        () -> order.add("first"),
                        () -> {
                            throw new IllegalStateException("boom");
                        },
                        () -> order.add("third")),
                hook -> {});

        assertDoesNotThrow(lifecycle::stop, "a throwing step never propagates out of stop");
        assertEquals(List.of("first", "third"), order, "later steps still run after a failing one");
    }

    @Test
    void shutdownGracefullyTerminatesCleanlyWithoutForcing() {
        FakeExecutor executor = new FakeExecutor();
        executor.terminatesWithin = true;

        Lifecycle.shutdownGracefully(executor);

        assertTrue(executor.shutdownCalled, "shutdown is requested");
        assertFalse(executor.shutdownNowCalled, "no force when it terminates within the window");
        assertEquals(1, executor.awaitCalls, "awaitTermination is checked once on the clean path");
    }

    @Test
    void shutdownGracefullyForcesWhenItDoesNotTerminate() {
        FakeExecutor executor = new FakeExecutor();
        executor.terminatesWithin = false;

        Lifecycle.shutdownGracefully(executor);

        assertTrue(executor.shutdownCalled, "shutdown is requested first");
        assertTrue(executor.shutdownNowCalled, "shutdownNow forces a hung executor");
        assertEquals(2, executor.awaitCalls, "awaitTermination is checked before and after the force");
    }

    @Test
    void shutdownGracefullyRestoresInterruptStatus() throws InterruptedException {
        FakeExecutor executor = new FakeExecutor();
        executor.interruptOnAwait = true;

        boolean[] wasInterrupted = new boolean[1];
        Thread worker = new Thread(() -> {
            Lifecycle.shutdownGracefully(executor);
            wasInterrupted[0] = Thread.currentThread().isInterrupted();
        });
        worker.start();
        worker.join(2000);

        assertTrue(executor.shutdownNowCalled, "an interrupt forces shutdownNow");
        assertTrue(wasInterrupted[0], "the interrupt status is restored");
    }

    /** A minimal {@link java.util.concurrent.ExecutorService} that records the shutdown dance. */
    private static final class FakeExecutor extends AbstractExecutorService {
        boolean shutdownCalled;
        boolean shutdownNowCalled;
        int awaitCalls;
        boolean terminatesWithin;
        boolean interruptOnAwait;

        @Override
        public void shutdown() {
            shutdownCalled = true;
        }

        @Override
        public List<Runnable> shutdownNow() {
            shutdownNowCalled = true;
            return List.of();
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
            awaitCalls++;
            if (interruptOnAwait) {
                throw new InterruptedException("test interrupt");
            }
            return terminatesWithin;
        }

        @Override
        public boolean isShutdown() {
            return shutdownCalled;
        }

        @Override
        public boolean isTerminated() {
            return shutdownCalled;
        }

        @Override
        public void execute(Runnable command) {
            command.run();
        }
    }
}
