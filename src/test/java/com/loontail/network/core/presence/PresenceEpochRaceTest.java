package com.loontail.network.core.presence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.api.NetworkApi;
import com.loontail.network.core.diag.TestLog;
import com.loontail.network.core.model.NetworkStatus;
import com.loontail.network.core.session.NetworkSessionManager;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import org.junit.jupiter.api.Test;

/**
 * Pins the host-world epoch guard (audit core-session#12, ADR-0009). {@code createWorldSession}
 * returns a future the test completes by hand, so the {@code openWorld} success callback can be
 * delivered AFTER a concurrent {@code closeWorld}: the stale callback must no-op (no resurrected
 * session, {@code isHostingWorld()} stays false). A second scenario confirms the in-order open
 * (callback before any close) still records the world, so the guard only drops the racing case.
 */
class PresenceEpochRaceTest {

    private static final UUID WORLD = UUID.fromString("44444444-4444-4444-4444-444444444444");

    @Test
    void staleOpenCallbackAfterCloseDoesNotResurrectHosting() {
        openSuccessAfterCloseNoOps();
        openSuccessBeforeCloseStillHosts();
    }

    /**
     * The race: open is issued, then closeWorld runs (tick thread), and only THEN does the
     * createWorldSession future complete (HttpClient thread). The late callback must not
     * resurrect the cleared host state.
     */
    private static void openSuccessAfterCloseNoOps() {
        ManualApi api = new ManualApi();
        ScheduledExecutorService scheduler = newScheduler();
        PresenceService presence = new PresenceService(api, new FakeSession(), TestLog.NOOP, scheduler);
        try {
            CompletableFuture<UUID> opened = presence.openWorld(false, 25565);
            assertFalse(presence.isHostingWorld(), "open is still pending — not hosting yet");

            presence.closeWorld();
            assertFalse(presence.isHostingWorld(), "closeWorld leaves no host state");

            // The create future now completes — the stale success callback arrives after the close.
            api.createGate.complete(world());
            opened.join();

            assertFalse(presence.isHostingWorld(),
                    "stale open-after-close callback must NOT resurrect hosting");
            assertNull(presence.currentWorldSessionId(),
                    "no world id is resurrected by the stale callback");
            assertNull(presence.currentWorld(), "no cached world is resurrected");
            assertEquals(-1, presence.lanPort(), "no lan port is resurrected");
            // closeWorld ran before the id resolved (the create was still pending), so there was
            // no backend session to close; the stale callback must not issue one either.
            assertEquals(0, api.closeCalls, "no backend close — the world id never reached closeWorld");
        } finally {
            presence.shutdown();
            scheduler.shutdownNow();
        }
    }

    /** Control: callback delivered before any close still records the host world. */
    private static void openSuccessBeforeCloseStillHosts() {
        ManualApi api = new ManualApi();
        ScheduledExecutorService scheduler = newScheduler();
        PresenceService presence = new PresenceService(api, new FakeSession(), TestLog.NOOP, scheduler);
        try {
            CompletableFuture<UUID> opened = presence.openWorld(true, 25565);
            api.createGate.complete(world());
            UUID id = opened.join();

            assertEquals(WORLD, id, "openWorld resolves with the new world id");
            assertTrue(presence.isHostingWorld(), "in-order open records hosting state");
            assertEquals(WORLD, presence.currentWorldSessionId(), "world id is recorded");
            assertEquals(25565, presence.lanPort(), "lan port is recorded");
            assertTrue(presence.isJoinable(), "free-join world is joinable");
            assertEquals(NetworkStatus.JOINABLE, api.lastStatus, "free-join advertises JOINABLE");
        } finally {
            presence.shutdown();
            scheduler.shutdownNow();
        }
    }

    private static ScheduledExecutorService newScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "test-scheduler");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static Dtos.WorldSessionDto world() {
        return new Dtos.WorldSessionDto(WORLD, UUID.randomUUID(), "open", 5, 0, "host_only", null, null);
    }

    private static final class FakeSession extends NetworkSessionManager {
        @Override
        public boolean isAuthenticated() {
            return true;
        }
    }

    /**
     * A {@link NetworkApi} whose {@code createWorldSession} returns a future the test completes by
     * hand ({@link #createGate}), so the open-success callback's timing is controllable. Records
     * status/close calls; every other method fails loudly if reached.
     */
    private static final class ManualApi implements NetworkApi {
        final CompletableFuture<Dtos.WorldSessionDto> createGate = new CompletableFuture<>();
        NetworkStatus lastStatus;
        int closeCalls;

        @Override
        public CompletableFuture<Dtos.WorldSessionDto> createWorldSession(Integer maxPlayers) {
            return createGate;
        }

        @Override
        public CompletableFuture<Dtos.StatusResponse> setStatus(NetworkStatus status, UUID worldSessionId) {
            lastStatus = status;
            return CompletableFuture.completedFuture(new Dtos.StatusResponse(status.wireValue()));
        }

        @Override
        public CompletableFuture<Void> closeWorldSession(UUID id) {
            closeCalls++;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Dtos.WorldSessionDto> updateWorldSession(
                UUID id, Integer maxPlayers, String status, String invitePolicy) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.StatusResponse> heartbeat() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.BootstrapResponse> bootstrap(
                com.loontail.network.core.model.MinecraftSessionData session,
                String minecraftVersion, String modVersion, String loader) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.SearchResultDto>> searchUsers(String query) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.FriendPresenceDto>> listFriends() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.FriendRequestDto> sendFriendRequest(UUID toUserId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.FriendRequestDto>> incomingFriendRequests() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.FriendRequestDto> acceptFriendRequest(UUID requestId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.FriendRequestDto> declineFriendRequest(UUID requestId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Void> removeFriend(UUID userId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.JoinTicketDto> createJoinTicket(UUID worldSessionId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.JoinRequestDto> createJoinRequest(UUID worldSessionId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.JoinRequestDto>> incomingJoinRequests() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.JoinRequestDto> acceptJoinRequest(UUID id) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.JoinRequestDto> declineJoinRequest(UUID id) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.WorldInviteDto> createInvite(UUID worldSessionId, UUID inviteeUserId) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.WorldInviteDto>> incomingInvites() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.WorldInviteDto>> outgoingInvites() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<List<Dtos.WorldInviteDto>> pendingApprovalInvites() {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.JoinTicketDto> acceptInvite(UUID id) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.WorldInviteDto> declineInvite(UUID id) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Dtos.WorldInviteDto> approveInvite(UUID id) {
            throw notExercised();
        }

        @Override
        public CompletableFuture<Void> revokeInvite(UUID id) {
            throw notExercised();
        }

        private static UnsupportedOperationException notExercised() {
            return new UnsupportedOperationException("not exercised by PresenceEpochRaceTest");
        }
    }
}
