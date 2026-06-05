package com.loontail.network.agent;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Pins the {@link JoinController} {@code JoinState} epoch-record async-race fix (W6-T09, ADR-0009,
 * audit #20/#60): a connect callback that completes AFTER a clear bumped the epoch must no-op
 * instead of resurrecting the torn-down join, and the grace timeout must fire off the injected
 * {@link java.time.Clock} so it is deterministic. Driven entirely with fakes (no live IO) via
 * {@link JoinControllerFixture}; the {@link JoinControllerFixture.DirectExecutor} runs the
 * background work inline so the close is observable synchronously.
 */
final class JoinStateEpochTest {

    private static void enterAndLeave(JoinControllerFixture f) throws Exception {
        // PENDING → WAITING: at the menu, the deferred connect issues.
        f.bridge.inWorld = false;
        f.controller.tick(new Object());
        // WAITING → ENTERED: the player is now inside the friend's world.
        f.bridge.inWorld = true;
        f.controller.tick(new Object());
        // ENTERED → cleared: the player left the friend's world (bumps the epoch).
        f.bridge.inWorld = false;
        f.controller.tick(new Object());
    }

    @Test
    void staleConnectCallbackNoOpsAfterAClear() throws Exception {
        JoinControllerFixture f = new JoinControllerFixture();
        UUID worldA = UUID.randomUUID();
        UUID worldB = UUID.randomUUID();

        // Two connects are in flight at the same epoch (0); only B's tunnel comes back first.
        var futureA = new java.util.concurrent.CompletableFuture<Integer>();
        f.join.nextConnect = futureA;
        f.controller.requestConnect(JoinControllerFixture.ticket(worldA, "friends"), "A");

        var futureB = new java.util.concurrent.CompletableFuture<Integer>();
        f.join.nextConnect = futureB;
        f.controller.requestConnect(JoinControllerFixture.ticket(worldB, "friends"), "B");

        // B's tunnel opens and establishes the live join at epoch 0.
        futureB.complete(5000);
        assertEquals(worldB, f.controller.joinedWorldSessionId(), "B is the live joined world");
        assertEquals(1, f.ui.joinReadyCalls, "only B surfaced a join-ready");

        // The B join runs its full lifecycle and is cleared — which bumps the epoch.
        enterAndLeave(f);
        assertNull(f.controller.joinedWorldSessionId(), "the B join was cleared");
        int closesAfterClear = f.relay.closeGuestCalls.get();

        // A's tunnel finally opens, but its callback was issued before the clear: the epoch no
        // longer matches, so it must NOT resurrect the join — and it closes the orphan tunnel.
        futureA.complete(6000);
        assertNull(f.controller.joinedWorldSessionId(),
                "the stale A callback must not resurrect a cleared join");
        assertEquals(1, f.ui.joinReadyCalls, "the stale callback shows no join-ready");
        assertEquals(closesAfterClear + 1, f.relay.closeGuestCalls.get(),
                "the orphaned tunnel from the stale callback is closed");
    }

    @Test
    void graceTimeoutFiresDeterministicallyViaTheClock() throws Exception {
        JoinControllerFixture f = new JoinControllerFixture();
        UUID world = UUID.randomUUID();

        f.controller.requestConnect(JoinControllerFixture.ticket(world, "friends"), "W");
        f.join.nextConnect.complete(5000);
        assertNotNull(f.controller.joinedWorldSessionId(), "the join is established");

        // At the menu, the deferred connect issues and arms the grace window (now + 30s).
        f.bridge.inWorld = false;
        f.controller.tick(new Object());
        assertEquals(1, f.bridge.connectAddresses.size(), "the deferred Direct Connect fired once");

        // Just under the window: the player hasn't entered, but the join must NOT be dropped yet.
        f.clock.advanceMillis(29_000);
        f.controller.tick(new Object());
        assertNotNull(f.controller.joinedWorldSessionId(), "still joined before the grace deadline");

        // Past the window: the connect never produced a world → clear with the failure toast.
        f.clock.advanceMillis(2_000);
        f.controller.tick(new Object());
        assertNull(f.controller.joinedWorldSessionId(), "the join is cleared once grace expires");
        assertEquals(Lang.t("loontail.network.toast.join_failed"), f.ui.lastToastTitle,
                "the grace-expiry path raised the join-failed toast");
    }
}
