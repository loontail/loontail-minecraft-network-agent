package com.loontail.network.core.signaling;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.diag.TestLog;

import java.util.UUID;

import org.junit.jupiter.api.Test;

/**
 * Drives {@link SignalEventCodec} directly — the codec extracted from {@link SignalingClient} in
 * W4-T08 — without going through {@code onText} or the frame buffer. Pins the same fail-soft
 * contract {@code SignalingClientTest} pins at the transport boundary: well-formed events route to
 * the right callback with parsed UUIDs/DTOs, and every malformed shape (non-JSON, missing
 * {@code type}, unknown type, missing required field, bad UUID) is dropped without throwing through
 * the listener loop. Both the {@code String} and the parsed-{@link JsonObject} entry points are
 * exercised.
 */
class SignalEventCodecTest {

    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WORLD = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final Gson gson = new Gson();
    private final Recorder listener = new Recorder();
    private final SignalEventCodec codec = new SignalEventCodec(listener, TestLog.NOOP);

    @Test
    void routesWellFormedStringPayloadsToTheRightCallback() {
        codec.dispatch("{\"type\":\"friendRemoved\",\"userId\":\"" + USER + "\"}");
        assertEquals(USER, listener.removedFriend, "friendRemoved routes with a parsed UUID");

        codec.dispatch("{\"type\":\"presenceUpdate\",\"userId\":\"" + USER + "\"}");
        assertEquals(USER, listener.presenceUser, "presenceUpdate routes with a parsed UUID");

        codec.dispatch("{\"type\":\"friendRequest\",\"requestId\":\"" + USER
                + "\",\"fromUser\":{\"id\":\"" + USER + "\",\"username\":\"alice\"}}");
        assertEquals(USER, listener.friendRequestId, "friendRequest routes with a parsed UUID");
        assertNotNull(listener.friendRequestUser, "friendRequest carries the embedded user DTO");
        assertEquals("alice", listener.friendRequestUser.username(), "embedded user DTO is parsed");

        codec.dispatch("{\"type\":\"worldPolicyChanged\",\"worldSessionId\":\"" + WORLD
                + "\",\"invitePolicy\":\"friends_of_friends\"}");
        assertEquals(WORLD, listener.policyWorld, "worldPolicyChanged routes the world id");
        assertEquals("friends_of_friends", listener.policy, "worldPolicyChanged carries the policy");
    }

    @Test
    void routesAnAlreadyParsedJsonObject() {
        JsonObject event = gson.fromJson(
                "{\"type\":\"presenceUpdate\",\"userId\":\"" + USER + "\"}", JsonObject.class);
        codec.dispatch(event);
        assertEquals(1, listener.calls, "the JsonObject entry point routes exactly once");
        assertEquals(USER, listener.presenceUser, "the JsonObject entry point parses the UUID");
    }

    @Test
    void dropsEveryMalformedShapeWithoutThrowing() {
        assertDropped("not valid json at all", "non-JSON payload");
        assertDropped("", "empty payload");
        assertDropped("   ", "whitespace payload");
        assertDropped("{\"noType\":1}", "object without a type");
        assertDropped("{\"type\":\"brandNewEventType\"}", "unknown event type");
        assertDropped("{\"type\":\"friendRemoved\"}", "missing required userId field");
        assertDropped("{\"type\":\"presenceUpdate\",\"userId\":\"not-a-uuid\"}", "malformed UUID");
        assertDropped("{\"type\":\"worldPolicyChanged\",\"worldSessionId\":\"" + WORLD + "\"}",
                "worldPolicyChanged missing invitePolicy");
    }

    @Test
    void aNullJsonObjectIsDropped() {
        assertDoesNotThrow(() -> codec.dispatch((JsonObject) null));
        assertEquals(0, listener.calls, "a null parsed object produces no callback");
    }

    private void assertDropped(String payload, String label) {
        int before = listener.calls;
        assertDoesNotThrow(() -> codec.dispatch(payload), label + " must not throw");
        assertEquals(before, listener.calls, label + " produces no callback");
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

        @Override public void onFriendRequestAccepted(UUID requestId, Dtos.UserDto byUser) { calls++; }
        @Override public void onJoinRequest(UUID r, UUID w, Dtos.UserDto u) { calls++; }
        @Override public void onJoinRequestAccepted(UUID r, Dtos.JoinTicketDto t) { calls++; }
        @Override public void onJoinRequestDeclined(UUID requestId) { calls++; }
        @Override public void onGuestArriving(UUID r, UUID w, Dtos.UserDto u) { calls++; }
        @Override public void onWorldInvite(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto h) { calls++; }
        @Override public void onInviteApprovalRequest(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto b) {
            calls++;
        }
        @Override public void onFriendRequestDeclined(UUID requestId) { calls++; }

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
}
