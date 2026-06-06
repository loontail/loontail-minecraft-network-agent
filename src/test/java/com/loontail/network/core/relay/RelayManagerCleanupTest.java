package com.loontail.network.core.relay;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.loontail.network.core.diag.TestLog;

import java.net.http.HttpClient;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * Pins the closer-list lifecycle (the unbounded-growth finding): {@code closeAll()} runs
 * each registered closer exactly once and empties the list, and a second {@code closeAll()}
 * is a no-op. Uses the package-private {@code register} seam so it stays offline (real relays
 * would open a network tunnel).
 */
class RelayManagerCleanupTest {

    @Test
    void closeAllRunsEachCloserOnceAndIsIdempotent() {
        RelayManager manager = new RelayManager(
                "ws://localhost:8080", () -> "token", () -> 12345, TestLog.NOOP,
                HttpClient.newHttpClient());
        AtomicInteger closes = new AtomicInteger();

        manager.register(closes::incrementAndGet);
        manager.register(closes::incrementAndGet);
        manager.register(closes::incrementAndGet);
        assertEquals(3, manager.openRelayCount(), "three closers registered");

        manager.closeAll();
        assertEquals(3, closes.get(), "each closer ran exactly once");
        assertEquals(0, manager.openRelayCount(), "closer list emptied");

        manager.closeAll();
        assertEquals(3, closes.get(), "a second closeAll runs nothing (idempotent)");
    }
}
