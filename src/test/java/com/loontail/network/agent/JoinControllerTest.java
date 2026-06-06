package com.loontail.network.agent;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioral coverage for the {@link JoinController} state machine carved out of the former
 * {@code AgentClient} (ADR-0015, the deferred-from-W6-T07 controller test). Drives the deferred
 * Direct-Connect, the save-and-leave-to-join step, the entered-then-left teardown, the
 * invite-policy update, and the failure paths against fakes via {@link JoinControllerFixture} —
 * no statics, no live IO. Behavior-equivalent to the pre-split orchestrator.
 */
final class JoinControllerTest {

    @Test
    void aReadyTunnelSurfacesAJoinReadyAndDefersTheConnect() {
        JoinControllerFixture f = new JoinControllerFixture();
        UUID world = UUID.randomUUID();

        f.controller.requestConnect(JoinControllerFixture.ticket(world, "friends_of_friends"), "Bob");
        f.join.nextConnect.complete(5005);

        assertEquals(world, f.controller.joinedWorldSessionId(), "the joined world is tracked");
        assertTrue(f.controller.joinedWorldAllowsFriendInvites(),
                "friends_of_friends ticket allows friend invites");
        assertEquals("127.0.0.1:5005", f.ui.lastJoinReadyAddress, "the loopback address is surfaced");
        assertEquals(world, f.ui.lastJoinReadyWorld, "the join-ready carries the world id");
        assertTrue(f.bridge.connectAddresses.isEmpty(), "the connect is deferred, not issued yet");
    }

    @Test
    void anIncompatibleHostTicketIsRefusedBeforeOpeningTheTunnel() {
        JoinControllerFixture f = new JoinControllerFixture();
        // The fixture's local identity is 1.21.4/vanilla; this host is on a different version.
        f.controller.requestConnect(JoinControllerFixture.ticket(
                UUID.randomUUID(), "friends", "1.21.5", "vanilla"), "Bob");

        assertNull(f.controller.joinedWorldSessionId(), "an incompatible host establishes no join");
        assertEquals(0, f.ui.joinReadyCalls, "no join-ready for an incompatible host");
        assertEquals(1, f.ui.toastCalls, "the refusal is surfaced as a toast");
        assertNull(f.join.lastTicket, "connectWithTicket is never called for an incompatible host");
    }

    @Test
    void aHostWithAnUnknownLoaderIsRefused() {
        JoinControllerFixture f = new JoinControllerFixture();
        // Same version, but the host reported no loader (null) → cannot verify → refused.
        f.controller.requestConnect(JoinControllerFixture.ticket(
                UUID.randomUUID(), "friends", JoinControllerFixture.LOCAL_VERSION, null), "Bob");

        assertNull(f.controller.joinedWorldSessionId(), "an unknown host loader is refused");
        assertEquals(0, f.ui.joinReadyCalls, "no join-ready for an unknown host loader");
        assertNull(f.join.lastTicket, "connectWithTicket is never called");
    }

    @Test
    void aNullTicketIsIgnored() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.controller.requestConnect(null, "Bob");
        assertNull(f.controller.joinedWorldSessionId(), "a null ticket establishes no join");
        assertEquals(0, f.ui.joinReadyCalls, "no join-ready for a null ticket");
    }

    @Test
    void aFailedTunnelSurfacesAnErrorAndKeepsNoJoin() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.controller.requestConnect(JoinControllerFixture.ticket(UUID.randomUUID(), "friends"), "Bob");

        f.join.nextConnect.completeExceptionally(new IllegalStateException("relay down"));

        assertNull(f.controller.joinedWorldSessionId(), "a failed tunnel leaves no joined world");
        assertEquals(1, f.ui.toastErrorCalls, "the failure is surfaced as an error toast");
        assertEquals(0, f.ui.joinReadyCalls, "no join-ready on failure");
    }

    @Test
    void connectFromInsideOwnWorldSchedulesSaveAndLeaveExactlyOnce() throws Exception {
        JoinControllerFixture f = new JoinControllerFixture();
        f.controller.requestConnect(JoinControllerFixture.ticket(UUID.randomUUID(), "friends"), "Bob");
        f.join.nextConnect.complete(5005);

        // The player is still inside their OWN singleplayer world.
        f.bridge.inWorld = true;
        f.controller.tick(new Object());
        f.controller.tick(new Object());

        assertEquals(1, f.bridge.leaveWithSaveCalls, "save-and-leave is scheduled once per pending join");
        assertTrue(f.bridge.connectAddresses.isEmpty(), "the Direct Connect waits until at the menu");
    }

    @Test
    void connectIssuesOnceTheMenuIsReachedThenTracksEnterAndLeave() throws Exception {
        JoinControllerFixture f = new JoinControllerFixture();
        UUID world = UUID.randomUUID();
        f.controller.requestConnect(JoinControllerFixture.ticket(world, "friends"), "Bob");
        f.join.nextConnect.complete(5005);

        // At the menu: the deferred connect fires.
        f.bridge.inWorld = false;
        f.controller.tick(new Object());
        assertEquals(1, f.bridge.connectAddresses.size(), "the Direct Connect issues at the menu");
        assertEquals("127.0.0.1:5005", f.bridge.connectAddresses.get(0), "to the loopback tunnel");
        assertEquals(world, f.controller.joinedWorldSessionId(), "still joined while connecting");

        // The player enters the friend's world, then leaves it → the join is torn down.
        f.bridge.inWorld = true;
        f.controller.tick(new Object());
        assertEquals(world, f.controller.joinedWorldSessionId(), "still joined while in the world");

        f.bridge.inWorld = false;
        f.controller.tick(new Object());
        assertNull(f.controller.joinedWorldSessionId(), "leaving the friend's world clears the join");
        assertTrue(f.relay.closeGuestCalls.get() >= 1, "the guest tunnel is closed on teardown");
    }

    @Test
    void invitePolicyUpdateOnlyAffectsTheMatchingWorld() {
        JoinControllerFixture f = new JoinControllerFixture();
        UUID world = UUID.randomUUID();
        f.controller.requestConnect(JoinControllerFixture.ticket(world, "friends"), "Bob");
        f.join.nextConnect.complete(5005);
        assertFalse(f.controller.joinedWorldAllowsFriendInvites(), "starts approval-only");

        f.controller.onJoinedWorldPolicyChanged(UUID.randomUUID(), "friends_of_friends");
        assertFalse(f.controller.joinedWorldAllowsFriendInvites(),
                "a different world's policy change is ignored");

        f.controller.onJoinedWorldPolicyChanged(world, "friends_of_friends");
        assertTrue(f.controller.joinedWorldAllowsFriendInvites(),
                "the matching world's policy is applied");
    }

    @Test
    void connectIsNotIssuedWhenAutoJoinIsUnsupported() throws Exception {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.supportsAutoJoin = false;
        f.controller.requestConnect(JoinControllerFixture.ticket(UUID.randomUUID(), "friends"), "Bob");
        f.join.nextConnect.complete(5005);

        f.bridge.inWorld = false;
        f.controller.tick(new Object());

        assertTrue(f.bridge.connectAddresses.isEmpty(),
                "without AUTO_JOIN support the deferred connect never issues");
    }
}
