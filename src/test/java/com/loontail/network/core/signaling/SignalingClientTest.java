package com.loontail.network.core.signaling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.diag.TestLog;

import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.Test;

/**
 * Drives the signaling WebSocket text-frame boundary ({@code onText} → {@code dispatch})
 * with a recording {@link ServerEventListener} and a no-op {@link WebSocket}, fully
 * offline. Pins two things: well-formed events route to the right callback with parsed
 * UUIDs/DTOs, and every malformed shape (non-JSON, missing {@code type}, unknown type,
 * a missing required field, a bad UUID, a missing {@code invitePolicy}) is dropped
 * without throwing through the listener loop — the safe-mode guarantee for server input.
 */
class SignalingClientTest {

    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WORLD = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void routesWellFormedEventsAndDropsMalformedOnes() {
        Recorder listener = new Recorder();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "test-scheduler");
            thread.setDaemon(true);
            return thread;
        });
        SignalingClient client = new SignalingClient(
                "ws://localhost:0", () -> "token", listener, TestLog.NOOP,
                HttpClient.newHttpClient(), scheduler);
        try {
            routesWellFormedEvents(client, listener);
            dropsMalformedEvents(client, listener);
        } finally {
            client.disconnect();
            scheduler.shutdownNow();
        }
    }

    private static void routesWellFormedEvents(SignalingClient client, Recorder listener) {
        feed(client, "{\"type\":\"friendRemoved\",\"userId\":\"" + USER + "\"}");
        assertEquals(USER, listener.removedFriend, "friendRemoved routes with a parsed UUID");

        feed(client, "{\"type\":\"presenceUpdate\",\"userId\":\"" + USER + "\"}");
        assertEquals(USER, listener.presenceUser, "presenceUpdate routes with a parsed UUID");

        feed(client, "{\"type\":\"friendRequest\",\"requestId\":\"" + USER
                + "\",\"fromUser\":{\"id\":\"" + USER + "\",\"username\":\"alice\"}}");
        assertEquals(USER, listener.friendRequestId, "friendRequest routes with a parsed UUID");
        assertNotNull(listener.friendRequestUser, "friendRequest carries the embedded user DTO");
        assertEquals("alice", listener.friendRequestUser.username(), "embedded user DTO is parsed");

        feed(client, "{\"type\":\"worldPolicyChanged\",\"worldSessionId\":\"" + WORLD
                + "\",\"invitePolicy\":\"friends_of_friends\"}");
        assertEquals(WORLD, listener.policyWorld, "worldPolicyChanged routes the world id");
        assertEquals("friends_of_friends", listener.policy, "worldPolicyChanged carries the policy");
    }

    private static void dropsMalformedEvents(SignalingClient client, Recorder listener) {
        assertDropped(client, listener, "not valid json at all", "non-JSON payload");
        assertDropped(client, listener, "", "empty payload");
        assertDropped(client, listener, "   ", "whitespace payload");
        assertDropped(client, listener, "{\"noType\":1}", "object without a type");
        assertDropped(client, listener, "{\"type\":\"brandNewEventType\"}", "unknown event type");
        assertDropped(client, listener, "{\"type\":\"friendRemoved\"}", "missing required userId field");
        assertDropped(client, listener, "{\"type\":\"presenceUpdate\",\"userId\":\"not-a-uuid\"}",
                "malformed UUID");
        assertDropped(client, listener, "{\"type\":\"worldPolicyChanged\",\"worldSessionId\":\"" + WORLD
                + "\"}", "worldPolicyChanged missing invitePolicy");
    }

    /** Feed one malformed payload and assert it produced no callback and did not throw. */
    private static void assertDropped(SignalingClient client, Recorder listener, String payload,
                                      String label) {
        int before = listener.calls;
        feed(client, payload); // must not throw
        assertEquals(before, listener.calls, label + " produces no callback");
    }

    /** Deliver one complete text frame through the real onText path (last == true). */
    private static void feed(SignalingClient client, String payload) {
        client.onText(new NoopSocket(), payload, true);
    }

    /** Counts every callback and captures the arguments the assertions check. */
    private static final class Recorder implements ServerEventListener {
        int calls;
        UUID removedFriend;
        UUID presenceUser;
        UUID friendRequestId;
        Dtos.UserDto friendRequestUser;
        UUID policyWorld;
        String policy;

        @Override
        public void onFriendRequest(UUID requestId, Dtos.UserDto fromUser) {
            calls++;
            friendRequestId = requestId;
            friendRequestUser = fromUser;
        }

        @Override
        public void onFriendRequestAccepted(UUID requestId, Dtos.UserDto byUser) {
            calls++;
        }

        @Override
        public void onJoinRequest(UUID requestId, UUID worldSessionId, Dtos.UserDto fromUser) {
            calls++;
        }

        @Override
        public void onJoinRequestAccepted(UUID requestId, Dtos.JoinTicketDto ticket) {
            calls++;
        }

        @Override
        public void onJoinRequestDeclined(UUID requestId) {
            calls++;
        }

        @Override
        public void onGuestArriving(UUID relaySessionId, UUID worldSessionId, Dtos.UserDto guestUser) {
            calls++;
        }

        @Override
        public void onWorldInvite(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter,
                                  Dtos.UserDto host) {
            calls++;
        }

        @Override
        public void onInviteApprovalRequest(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter,
                                            Dtos.UserDto invitee) {
            calls++;
        }

        @Override
        public void onFriendRequestDeclined(UUID requestId) {
            calls++;
        }

        @Override
        public void onFriendRemoved(UUID userId) {
            calls++;
            removedFriend = userId;
        }

        @Override
        public void onPresenceUpdate(UUID userId) {
            calls++;
            presenceUser = userId;
        }

        @Override
        public void onWorldPolicyChanged(UUID worldSessionId, String invitePolicy) {
            calls++;
            policyWorld = worldSessionId;
            policy = invitePolicy;
        }
    }

    /** A WebSocket that does nothing — onText only calls {@code request(long)} on it. */
    private static final class NoopSocket implements WebSocket {
        @Override
        public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            return null;
        }

        @Override
        public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return null;
        }

        @Override
        public CompletableFuture<WebSocket> sendPing(ByteBuffer message) {
            return null;
        }

        @Override
        public CompletableFuture<WebSocket> sendPong(ByteBuffer message) {
            return null;
        }

        @Override
        public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            return null;
        }

        @Override
        public void request(long n) {
        }

        @Override
        public String getSubprotocol() {
            return "";
        }

        @Override
        public boolean isOutputClosed() {
            return false;
        }

        @Override
        public boolean isInputClosed() {
            return false;
        }

        @Override
        public void abort() {
        }
    }
}
