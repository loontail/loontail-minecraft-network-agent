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
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

/**
 * Pins the host world-session state machine that gates relay/advertising. Uses a
 * recording {@link NetworkApiClient} returning completed futures and an authentication
 * stub, so transitions run synchronously and fully offline: {@code openWorld} sets the
 * world/lan-port/joinable state and the right status; {@code setJoinable}/
 * {@code updateWorldSettings} update it; {@code closeWorld} clears it; and an
 * unauthenticated session never issues a remote call (no impossible local state).
 */
class PresenceServiceStateTest {

    private static final UUID WORLD = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Test
    void hostWorldStateMachineTransitionsCorrectly() {
        initialStateIsNotHosting();
        openWorldSetsHostingState();
        openWorldJoinableAdvertisesJoinable();
        setJoinableUpdatesStatusWhileHosting();
        updateWorldSettingsAppliesInvitePolicy();
        updateWorldSettingsIsNoopWhenNotHosting();
        closeWorldClearsState();
        unauthenticatedSkipsRemoteCalls();
        unauthenticatedWhileHostingSkipsRemoteCalls();
        doubleStartSchedulesExactlyOneHeartbeat();
    }

    private static void initialStateIsNotHosting() {
        withPresence((api, session, presence) -> {
            assertFalse(presence.isHostingWorld(), "fresh service is not hosting");
            assertFalse(presence.isJoinable(), "fresh service is not joinable");
            assertNull(presence.currentWorld(), "no world before openWorld");
            assertNull(presence.currentWorldSessionId(), "no world id before openWorld");
            assertEquals(-1, presence.lanPort(), "no lan port before openWorld");
        });
    }

    private static void openWorldSetsHostingState() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            UUID id = presence.openWorld(false, 25565).join();

            assertEquals(WORLD, id, "openWorld resolves with the new world id");
            assertTrue(presence.isHostingWorld(), "openWorld sets hosting state");
            assertEquals(WORLD, presence.currentWorldSessionId(), "world id is recorded");
            assertEquals(25565, presence.lanPort(), "lan port is recorded");
            assertFalse(presence.isJoinable(), "approval-only world is not joinable");
            assertEquals(Integer.valueOf(5), api.lastMaxPlayers, "world created with the fixed cap");
            assertEquals(NetworkStatus.IN_WORLD, api.lastStatus, "approval-only advertises IN_WORLD");
            assertEquals(WORLD, api.lastStatusWorld, "status carries the world id");
        });
    }

    private static void openWorldJoinableAdvertisesJoinable() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            presence.openWorld(true, 25565).join();
            assertTrue(presence.isJoinable(), "free-join world is joinable");
            assertEquals(NetworkStatus.JOINABLE, api.lastStatus, "free-join advertises JOINABLE");
        });
    }

    private static void setJoinableUpdatesStatusWhileHosting() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            presence.openWorld(false, 25565).join();
            int statusCallsBefore = api.statusCalls;

            presence.setJoinable(true);
            assertTrue(presence.isJoinable(), "setJoinable flips the local flag");
            assertEquals(statusCallsBefore + 1, api.statusCalls, "setJoinable issues one status update");
            assertEquals(NetworkStatus.JOINABLE, api.lastStatus, "setJoinable advertises JOINABLE");
            assertEquals(WORLD, api.lastStatusWorld, "status update targets the open world");
        });
    }

    private static void updateWorldSettingsAppliesInvitePolicy() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            presence.openWorld(false, 25565).join();
            api.updatedToReturn = world("friends_of_friends");

            Dtos.WorldSessionDto result =
                    presence.updateWorldSettings(null, "friends_of_friends").join();
            assertEquals(1, api.updateCalls, "updateWorldSettings issues one update");
            assertEquals("friends_of_friends", api.lastInvitePolicy, "the invite policy is forwarded");
            assertEquals("friends_of_friends", result.invitePolicyOrDefault(), "result carries the policy");
            assertEquals("friends_of_friends", presence.currentWorld().invitePolicyOrDefault(),
                    "the cached world is updated");
        });
    }

    private static void updateWorldSettingsIsNoopWhenNotHosting() {
        withPresence((api, session, presence) -> {
            Dtos.WorldSessionDto result = presence.updateWorldSettings(null, "friends_of_friends").join();
            assertNull(result, "not hosting returns the (null) cached world");
            assertEquals(0, api.updateCalls, "not hosting issues no update call");
        });
    }

    private static void closeWorldClearsState() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            presence.openWorld(true, 25565).join();

            presence.closeWorld();
            assertFalse(presence.isHostingWorld(), "closeWorld clears hosting state");
            assertNull(presence.currentWorld(), "closeWorld clears the cached world");
            assertNull(presence.currentWorldSessionId(), "closeWorld clears the world id");
            assertEquals(-1, presence.lanPort(), "closeWorld clears the lan port");
            assertFalse(presence.isJoinable(), "closeWorld clears the joinable flag");
            assertEquals(1, api.closeCalls, "closeWorld closes the remote session once");
            assertEquals(WORLD, api.lastClosed, "the right world session is closed");
        });
    }

    private static void unauthenticatedSkipsRemoteCalls() {
        RecordingApi api = new RecordingApi();
        FakeSession session = new FakeSession();
        session.authenticated = false;
        ScheduledExecutorService scheduler = newScheduler();
        PresenceService presence = new PresenceService(api, session, TestLog.NOOP, scheduler);
        try {
            presence.setJoinable(true);
            assertTrue(presence.isJoinable(), "setJoinable updates the local flag even unauthenticated");
            assertEquals(0, api.statusCalls, "setJoinable issues no remote call when not hosting");

            presence.closeWorld();
            assertEquals(0, api.closeCalls, "closeWorld issues no remote call when not hosting");
        } finally {
            presence.shutdown();
            scheduler.shutdownNow();
        }
    }

    /**
     * Opens a world while authenticated, then drops authentication, so {@code setJoinable} and
     * {@code closeWorld} can only avoid the remote call via the auth guard (the world id is
     * non-null) — pinning that guard, which a not-hosting scenario would short-circuit past.
     */
    private static void unauthenticatedWhileHostingSkipsRemoteCalls() {
        withPresence((api, session, presence) -> {
            api.worldToReturn = world("host_only");
            presence.openWorld(false, 25565).join();
            int statusCallsWhileHosting = api.statusCalls;

            session.authenticated = false;

            presence.setJoinable(true);
            assertTrue(presence.isJoinable(), "setJoinable updates the local flag even unauthenticated");
            assertEquals(statusCallsWhileHosting, api.statusCalls,
                    "the auth guard blocks setJoinable's remote call while still hosting");

            presence.closeWorld();
            assertEquals(0, api.closeCalls,
                    "the auth guard blocks closeWorld's remote call though a world was open");
            assertFalse(presence.isHostingWorld(), "closeWorld still clears local state when unauthenticated");
        });
    }

    /**
     * A repeat {@code start()} (a re-run bootstrap) must NOT stack a second heartbeat schedule:
     * the {@code AtomicBoolean} single-shot guard means exactly one {@code scheduleAtFixedRate}
     * happens however many times {@code start()} is called (audit core-root#16).
     */
    private static void doubleStartSchedulesExactlyOneHeartbeat() {
        CountingScheduler scheduler = new CountingScheduler();
        PresenceService presence =
                new PresenceService(new RecordingApi(), new FakeSession(), TestLog.NOOP, scheduler);
        try {
            presence.start();
            presence.start();
            assertEquals(1, scheduler.fixedRateSchedules.get(),
                    "a second start() does not schedule a second heartbeat");
        } finally {
            presence.shutdown();
            scheduler.shutdownNow();
        }
    }

    // --- fixtures ---------------------------------------------------------

    @FunctionalInterface
    private interface Scenario {
        void run(RecordingApi api, FakeSession session, PresenceService presence);
    }

    /** Build an authenticated service with recording fakes, run the scenario, always shut it down. */
    private static void withPresence(Scenario scenario) {
        RecordingApi api = new RecordingApi();
        FakeSession session = new FakeSession();
        ScheduledExecutorService scheduler = newScheduler();
        PresenceService presence = new PresenceService(api, session, TestLog.NOOP, scheduler);
        try {
            scenario.run(api, session, presence);
        } finally {
            presence.shutdown();
            scheduler.shutdownNow();
        }
    }

    /** A daemon scheduler owned by the test; the service no longer constructs its own (W4-T06). */
    private static ScheduledExecutorService newScheduler() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "test-scheduler");
            thread.setDaemon(true);
            return thread;
        });
    }

    private static Dtos.WorldSessionDto world(String invitePolicy) {
        return new Dtos.WorldSessionDto(WORLD, UUID.randomUUID(), "open", 5, 0, invitePolicy, null, null);
    }

    /**
     * A {@link NetworkApi} that records the presence calls and returns completed futures (no
     * I/O). Implementing the interface (not subclassing {@link com.loontail.network.core.api.NetworkApiClient})
     * means no live {@code HttpClient}/selector is constructed. Only the methods presence
     * exercises are recorded; the rest fail loudly if ever reached.
     */
    private static final class RecordingApi implements NetworkApi {
        Integer lastMaxPlayers;
        int statusCalls;
        NetworkStatus lastStatus;
        UUID lastStatusWorld;
        int updateCalls;
        String lastInvitePolicy;
        int closeCalls;
        UUID lastClosed;
        Dtos.WorldSessionDto worldToReturn;
        Dtos.WorldSessionDto updatedToReturn;

        @Override
        public CompletableFuture<Dtos.WorldSessionDto> createWorldSession(Integer maxPlayers) {
            lastMaxPlayers = maxPlayers;
            return CompletableFuture.completedFuture(worldToReturn);
        }

        @Override
        public CompletableFuture<Dtos.StatusResponse> setStatus(NetworkStatus status, UUID worldSessionId) {
            statusCalls++;
            lastStatus = status;
            lastStatusWorld = worldSessionId;
            return CompletableFuture.completedFuture(new Dtos.StatusResponse(status.wireValue()));
        }

        @Override
        public CompletableFuture<Dtos.WorldSessionDto> updateWorldSession(
                UUID id, Integer maxPlayers, String status, String invitePolicy) {
            updateCalls++;
            lastInvitePolicy = invitePolicy;
            return CompletableFuture.completedFuture(updatedToReturn);
        }

        @Override
        public CompletableFuture<Void> closeWorldSession(UUID id) {
            closeCalls++;
            lastClosed = id;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletableFuture<Dtos.StatusResponse> heartbeat() {
            return CompletableFuture.completedFuture(new Dtos.StatusResponse("online"));
        }

        // --- Unused by presence; never invoked in these scenarios ----------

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
            return new UnsupportedOperationException("not exercised by PresenceService");
        }
    }

    private static final class FakeSession extends NetworkSessionManager {
        boolean authenticated = true;

        @Override
        public boolean isAuthenticated() {
            return authenticated;
        }
    }

    /** A real scheduler that counts {@code scheduleAtFixedRate} calls — pins the single-shot start. */
    private static final class CountingScheduler extends ScheduledThreadPoolExecutor {
        final AtomicInteger fixedRateSchedules = new AtomicInteger();

        CountingScheduler() {
            super(1, runnable -> {
                Thread thread = new Thread(runnable, "test-scheduler");
                thread.setDaemon(true);
                return thread;
            });
        }

        @Override
        public ScheduledFuture<?> scheduleAtFixedRate(
                Runnable command, long initialDelay, long period, TimeUnit unit) {
            fixedRateSchedules.incrementAndGet();
            return super.scheduleAtFixedRate(command, initialDelay, period, unit);
        }
    }
}
