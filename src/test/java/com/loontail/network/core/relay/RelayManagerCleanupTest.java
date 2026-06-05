package com.loontail.network.core.relay;

import com.loontail.network.agent.test.Assert;
import com.loontail.network.core.diag.TestLog;

import java.net.http.HttpClient;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pins the closer-list lifecycle (the unbounded-growth finding): {@code closeAll()} runs
 * each registered closer exactly once and empties the list, and a second {@code closeAll()}
 * is a no-op. Uses the package-private {@code register} seam so it stays offline (real relays
 * would open a network tunnel).
 */
public final class RelayManagerCleanupTest {

    public static void run() {
        RelayManager manager = new RelayManager(
                "ws://localhost:8080", () -> "token", () -> 12345, TestLog.NOOP,
                HttpClient.newHttpClient());
        AtomicInteger closes = new AtomicInteger();

        manager.register(closes::incrementAndGet);
        manager.register(closes::incrementAndGet);
        manager.register(closes::incrementAndGet);
        Assert.equals(3, manager.openRelayCount(), "three closers registered");

        manager.closeAll();
        Assert.equals(3, closes.get(), "each closer ran exactly once");
        Assert.equals(0, manager.openRelayCount(), "closer list emptied");

        manager.closeAll();
        Assert.equals(3, closes.get(), "a second closeAll runs nothing (idempotent)");
    }
}
