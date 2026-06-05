package com.loontail.network.core.signaling;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.diag.TestLog;

import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link SignalingClient}'s text-frame buffering across multiple {@code onText} frames, and
 * the partial-frame-then-reconnect path, before the W4-T08 codec/transport split. Drives the real
 * {@code onText}/{@code onOpen} boundary with a no-op {@link WebSocket} and a recording listener,
 * fully offline. {@code SignalingClientTest} already pins the single-complete-frame dispatch /
 * malformed-drop matrix; this fixture adds the multi-frame and buffer-lifecycle invariants:
 *
 * <ul>
 *   <li>a message split over several frames (only the last with {@code last=true}) dispatches
 *       exactly once, with the concatenated payload routed to the right callback;</li>
 *   <li>a frame sequence that exceeds {@code MAX_MESSAGE_CHARS} is dropped without corrupting a
 *       following well-formed message;</li>
 *   <li>the buffer IS reset on reconnect ({@code onOpen}), so a partial frame left over from a
 *       mid-stream drop is discarded — the tail delivered after reconnect does NOT reassemble with
 *       it and cannot corrupt the next message (W4-T08, audit core-signaling#9).</li>
 * </ul>
 */
class SignalingFramingTest {

    private static final int MAX_MESSAGE_CHARS = 1 << 20;
    private static final UUID USER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID WORLD = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private final Recorder listener = new Recorder();
    private final WebSocket socket = new NoopSocket();
    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "test-scheduler");
                thread.setDaemon(true);
                return thread;
            });
    private final SignalingClient client = new SignalingClient(
            "ws://localhost:0", () -> "token", listener, TestLog.NOOP,
            HttpClient.newHttpClient(), scheduler);

    @AfterEach
    void shutdown() {
        client.disconnect();
        scheduler.shutdownNow();
    }

    /** Deliver one frame through the real onText path. */
    private void feed(String data, boolean last) {
        client.onText(socket, data, last);
    }

    @Test
    void multiFrameMessageUnderTheCapDispatchesExactlyOnce() {
        String json = "{\"type\":\"worldPolicyChanged\",\"worldSessionId\":\"" + WORLD
                + "\",\"invitePolicy\":\"friends_of_friends\"}";
        // Split the single logical message into three frames; only the last carries last=true.
        int third = json.length() / 3;
        feed(json.substring(0, third), false);
        feed(json.substring(third, 2 * third), false);
        assertEquals(0, listener.calls, "no dispatch until the final frame arrives");
        feed(json.substring(2 * third), true);

        assertEquals(1, listener.calls, "a multi-frame message dispatches exactly once");
        assertEquals(WORLD, listener.policyWorld, "the reassembled payload routes the world id");
        assertEquals("friends_of_friends", listener.policy, "the reassembled payload carries the policy");
    }

    @Test
    void frameSequenceOverTheCapIsDroppedWithoutCorruptingTheNextMessage() {
        // First frame fills the buffer to just under the cap; the second pushes it over, so the
        // whole accumulation is dropped and the buffer cleared (no dispatch).
        feed("x".repeat(MAX_MESSAGE_CHARS - 4), false);
        assertEquals(0, listener.calls, "an incomplete under-cap frame does not dispatch");
        feed("xxxxxxxx", true); // now buffer.length + data.length > MAX_MESSAGE_CHARS -> dropped
        assertEquals(0, listener.calls, "an over-cap frame sequence is dropped, not dispatched");

        // A subsequent well-formed complete message must still parse cleanly (buffer not corrupted).
        feed("{\"type\":\"presenceUpdate\",\"userId\":\"" + USER + "\"}", true);
        assertEquals(1, listener.calls, "the next clean message dispatches after an over-cap drop");
        assertEquals(USER, listener.presenceUser, "the next message is not corrupted by the dropped frames");
    }

    @Test
    void partialFrameIsDiscardedOnReconnectAndDoesNotCorruptTheNextMessage() {
        String json = "{\"type\":\"presenceUpdate\",\"userId\":\"" + USER + "\"}";
        int split = json.length() / 2;
        feed(json.substring(0, split), false); // partial frame buffered, not yet dispatched

        client.onOpen(socket); // reconnect: W4-T08 clears messageBuffer at the connection boundary

        // The tail of the dropped message, delivered as the first frame after reconnect, is NOT
        // prepended with the discarded head — on its own it is not a valid event and is dropped.
        feed(json.substring(split), true);
        assertEquals(0, listener.calls,
                "the pre-reconnect partial is discarded, so the orphaned tail does not reassemble");

        // A subsequent well-formed complete message must still parse cleanly (buffer not corrupted).
        feed(json, true);
        assertEquals(1, listener.calls,
                "a complete message after the reset dispatches exactly once");
        assertEquals(USER, listener.presenceUser,
                "the post-reconnect message is not corrupted by the discarded partial");
    }

    /** Counts every callback and captures the fields the assertions check. */
    private static final class Recorder implements ServerEventListener {
        int calls;
        UUID presenceUser;
        UUID policyWorld;
        String policy;

        @Override public void onFriendRequest(UUID r, Dtos.UserDto u) { calls++; }
        @Override public void onFriendRequestAccepted(UUID r, Dtos.UserDto u) { calls++; }
        @Override public void onJoinRequest(UUID r, UUID w, Dtos.UserDto u) { calls++; }
        @Override public void onJoinRequestAccepted(UUID r, Dtos.JoinTicketDto t) { calls++; }
        @Override public void onJoinRequestDeclined(UUID r) { calls++; }
        @Override public void onGuestArriving(UUID r, UUID w, Dtos.UserDto u) { calls++; }
        @Override public void onWorldInvite(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto h) { calls++; }
        @Override public void onInviteApprovalRequest(UUID i, UUID w, Dtos.UserDto a, Dtos.UserDto b) {
            calls++;
        }
        @Override public void onFriendRequestDeclined(UUID r) { calls++; }
        @Override public void onFriendRemoved(UUID u) { calls++; }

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

    /** A WebSocket that does nothing — onText/onOpen only call {@code request(long)} on it. */
    private static final class NoopSocket implements WebSocket {
        @Override public CompletableFuture<WebSocket> sendText(CharSequence data, boolean last) {
            return null;
        }
        @Override public CompletableFuture<WebSocket> sendBinary(ByteBuffer data, boolean last) {
            return null;
        }
        @Override public CompletableFuture<WebSocket> sendPing(ByteBuffer message) { return null; }
        @Override public CompletableFuture<WebSocket> sendPong(ByteBuffer message) { return null; }
        @Override public CompletableFuture<WebSocket> sendClose(int statusCode, String reason) {
            return null;
        }
        @Override public void request(long n) { }
        @Override public String getSubprotocol() { return ""; }
        @Override public boolean isOutputClosed() { return false; }
        @Override public boolean isInputClosed() { return false; }
        @Override public void abort() { }
    }
}
