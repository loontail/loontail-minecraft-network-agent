package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.model.Loader;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.join.JoinService;
import com.loontail.network.core.presence.PresenceService;
import com.loontail.network.core.relay.RelayManager;
import com.loontail.network.core.session.NetworkSessionManager;

import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Shared fakes for the {@link JoinController} tests (W6-T09): a controllable {@link McClient}, a
 * recording {@link NetworkUi}, a manually-advanced {@link Clock}, a same-thread {@link Executor},
 * and an {@link AgentRuntime} whose {@code join()}/{@code relay()} are fakes (a settable
 * connect future + a {@code closeGuest} counter) so a controller can be driven without live IO.
 * The other runtime collaborators are real but never exercised by the join paths.
 */
final class JoinControllerFixture {

    final FakeMcClient bridge = new FakeMcClient();
    final RecordingUi ui = new RecordingUi();
    final MutableClock clock = new MutableClock();
    final DirectExecutor background = new DirectExecutor();
    final FakeRelay relay = new FakeRelay();
    final FakeJoin join;
    final FakePresence presence;
    final AgentRuntime runtime;
    final JoinController controller;

    JoinControllerFixture() {
        AgentSettings settings = AgentSettings.from(key -> null, AgentArgs.parse(null));
        HttpClient httpClient = HttpClient.newHttpClient();
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "fixture-scheduler");
            t.setDaemon(true);
            return t;
        });
        NetworkSessionManager session = new NetworkSessionManager();
        NetworkApiClient api = new NetworkApiClient(settings.networkConfig().httpBaseUrl(),
                session::token, httpClient);
        this.presence = new FakePresence(api, session, scheduler);
        this.join = new FakeJoin(api, relay);
        LocalIdentity identity = new LocalIdentity(LOCAL_VERSION, Loader.VANILLA);
        this.runtime = new AgentRuntime(settings, httpClient, scheduler, session, api, presence,
                relay, join, identity);
        this.controller = new JoinController(bridge, runtime, ui, clock, background);
    }

    /** The fixture's local Minecraft version; tickets default to a matching host so the gate passes. */
    static final String LOCAL_VERSION = "1.21.4";

    /** A ticket whose host matches the fixture's local version/loader (compatibility gate passes). */
    static Dtos.JoinTicketDto ticket(UUID worldSessionId, String invitePolicy) {
        return ticket(worldSessionId, invitePolicy, LOCAL_VERSION, Loader.VANILLA.wireValue());
    }

    /** A ticket with an explicit host version/loader, to drive the compatibility gate. */
    static Dtos.JoinTicketDto ticket(UUID worldSessionId, String invitePolicy,
                                     String hostVersion, String hostLoader) {
        return new Dtos.JoinTicketDto("tkt", UUID.randomUUID(), worldSessionId,
                UUID.randomUUID(), "2099-01-01T00:00:00Z", invitePolicy, hostVersion, hostLoader);
    }

    /**
     * A controllable {@link McClient} for the join AND host controller tests: toggles for
     * capability/world/server state, and records the actions the controllers drive (connect,
     * save-and-leave, publish-to-LAN, online-mode). Methods neither controller touches throw.
     */
    static final class FakeMcClient implements McClient {

        boolean ready = true;
        boolean supportsAutoJoin = true;
        boolean supportsWorldHosting = true;
        boolean inWorld;
        boolean inWorldReady;
        final Object client = new Object();
        Object server;
        boolean serverPublished;
        int serverPort;
        boolean publishToLanResult = true;
        final List<String> connectAddresses = new ArrayList<>();
        int leaveWithSaveCalls;
        int publishToLanCalls;
        Boolean lastOnlineMode;

        @Override
        public boolean supports(Capability capability) {
            return switch (capability) {
                case AUTO_JOIN -> supportsAutoJoin;
                case WORLD_HOSTING -> supportsWorldHosting;
                default -> false;
            };
        }

        @Override
        public boolean inWorld(Object minecraft) {
            return inWorld;
        }

        @Override
        public void connectToServer(String address) {
            connectAddresses.add(address);
        }

        @Override
        public void requestLeaveWithSave() {
            leaveWithSaveCalls++;
        }

        private static UnsupportedOperationException notUsed() {
            return new UnsupportedOperationException("not exercised by the controller tests");
        }

        @Override
        public boolean tryInit(ClassLoader minecraftLoader) {
            throw notUsed();
        }

        @Override
        public boolean isReady() {
            return ready;
        }

        @Override
        public Object minecraft() {
            return client;
        }

        @Override
        public Object currentFont() {
            throw notUsed();
        }

        @Override
        public void execute(Object minecraft, Runnable task) {
            throw notUsed();
        }

        @Override
        public int screenWidth(Object screen) {
            throw notUsed();
        }

        @Override
        public int screenHeight(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean isTitleScreen(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean isPauseScreen(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean supportsInputEvents() {
            throw notUsed();
        }

        @Override
        public int keyEventCode(Object keyEvent) {
            throw notUsed();
        }

        @Override
        public double mouseEventX(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public double mouseEventY(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public int mouseEventButton(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public int charEventCodepoint(Object charEvent) {
            throw notUsed();
        }

        @Override
        public void fill(Object guiGraphics, int left, int top, int right, int bottom, int color) {
            throw notUsed();
        }

        @Override
        public void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                               boolean shadow) {
            throw notUsed();
        }

        @Override
        public int fontWidth(Object font, String text) {
            throw notUsed();
        }

        @Override
        public void enableScissor(Object guiGraphics, int left, int top, int right, int bottom) {
            throw notUsed();
        }

        @Override
        public void disableScissor(Object guiGraphics) {
            throw notUsed();
        }

        @Override
        public void pushZ(Object guiGraphics, double z) {
            throw notUsed();
        }

        @Override
        public void popZ(Object guiGraphics) {
            throw notUsed();
        }

        @Override
        public boolean supportsTextureIcons() {
            throw notUsed();
        }

        @Override
        public Object registerIconTexture(String id, byte[] png) {
            throw notUsed();
        }

        @Override
        public void blitIcon(Object guiGraphics, Object location, int x, int y, int size,
                             int textureSize, int color) {
            throw notUsed();
        }

        @Override
        public void toast(Object minecraft, String title, String body) {
            throw notUsed();
        }

        @Override
        public void playClick() {
            throw notUsed();
        }

        @Override
        public void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size) {
            throw notUsed();
        }

        @Override
        public void drawSelfFace(Object guiGraphics, int x, int y, int size) {
            throw notUsed();
        }

        @Override
        public Object singleplayerServer(Object minecraft) {
            return server;
        }

        @Override
        public boolean serverIsPublished(Object server) {
            return serverPublished;
        }

        @Override
        public int serverPort(Object server) {
            return serverPort;
        }

        @Override
        public boolean inWorldReady(Object minecraft) {
            return inWorldReady;
        }

        @Override
        public boolean publishToLan(Object server, boolean allowCommands) {
            publishToLanCalls++;
            serverPublished = publishToLanResult;
            return publishToLanResult;
        }

        @Override
        public void setServerOnlineMode(Object server, boolean online) {
            lastOnlineMode = online;
        }

        @Override
        public List<String[]> worldPlayers(Object server) {
            throw notUsed();
        }

        @Override
        public boolean cheatsAllowed(Object server) {
            throw notUsed();
        }

        @Override
        public void setCheatsAllowed(Object server, boolean allow) {
            throw notUsed();
        }

        @Override
        public void setPlayerOp(Object server, String uuid, boolean op) {
            throw notUsed();
        }

        @Override
        public void kickPlayer(Object server, String uuid, String reason) {
            throw notUsed();
        }
    }

    /** A {@link NetworkUi} that records what the controller asked it to show. */
    static final class RecordingUi implements NetworkUi {

        int refreshCalls;
        int toastCalls;
        int joinReadyCalls;
        int toastErrorCalls;
        String lastToastTitle;
        String lastJoinReadyAddress;
        UUID lastJoinReadyWorld;

        @Override
        public void refresh() {
            refreshCalls++;
        }

        @Override
        public void toast(String title, String body) {
            toastCalls++;
            lastToastTitle = title;
        }

        @Override
        public void toastError(Throwable error) {
            toastErrorCalls++;
        }

        @Override
        public void showJoinReady(String label, String address, UUID worldSessionId) {
            joinReadyCalls++;
            lastJoinReadyAddress = address;
            lastJoinReadyWorld = worldSessionId;
        }

        @Override
        public void onConnected(String username) {
        }

        @Override
        public void onConnecting() {
        }

        @Override
        public void clearPendingJoins() {
        }

        @Override
        public void hostingChanged() {
        }
    }

    /** A {@link Clock} whose instant is advanced manually so the grace deadline is deterministic. */
    static final class MutableClock extends Clock {

        private long millis;

        @Override
        public long millis() {
            return millis;
        }

        void advanceMillis(long delta) {
            millis += delta;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(millis);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** Runs the task inline so background-scheduled work is observable synchronously. */
    static final class DirectExecutor implements Executor {

        @Override
        public void execute(Runnable command) {
            command.run();
        }
    }

    /** A {@link RelayManager} that only counts {@code closeGuest}/{@code closeHost}; opens no socket. */
    static final class FakeRelay extends RelayManager {

        final AtomicInteger closeGuestCalls = new AtomicInteger();
        final AtomicInteger closeHostCalls = new AtomicInteger();

        FakeRelay() {
            super("ws://localhost", () -> null, () -> -1, AgentLog.RELAY, HttpClient.newHttpClient());
        }

        @Override
        public void closeGuest() {
            closeGuestCalls.incrementAndGet();
        }

        @Override
        public void closeHost() {
            closeHostCalls.incrementAndGet();
        }
    }

    /** A {@link JoinService} whose {@code connectWithTicket} returns a future the test controls. */
    static final class FakeJoin extends JoinService {

        CompletableFuture<Integer> nextConnect = new CompletableFuture<>();
        Dtos.JoinTicketDto lastTicket;

        FakeJoin(NetworkApiClient api, RelayManager relay) {
            super(api, relay);
        }

        @Override
        public CompletableFuture<Integer> connectWithTicket(Dtos.JoinTicketDto ticket) {
            lastTicket = ticket;
            return nextConnect;
        }
    }

    /**
     * A {@link PresenceService} that records {@code openWorld}/{@code closeWorld} and lets the
     * test control the open future and the hosting flag, so the host advertise path is driven
     * without live HTTP.
     */
    static final class FakePresence extends PresenceService {

        final List<int[]> openWorldCalls = new ArrayList<>();
        CompletableFuture<UUID> nextOpen = CompletableFuture.completedFuture(UUID.randomUUID());
        int closeWorldCalls;
        boolean hosting;

        FakePresence(NetworkApiClient api, NetworkSessionManager session,
                     ScheduledExecutorService scheduler) {
            super(api, session, AgentLog.NETWORK, scheduler);
        }

        @Override
        public CompletableFuture<UUID> openWorld(boolean joinable, int lanPort) {
            openWorldCalls.add(new int[]{joinable ? 1 : 0, lanPort});
            hosting = true;
            return nextOpen;
        }

        @Override
        public void closeWorld() {
            closeWorldCalls++;
            hosting = false;
        }

        @Override
        public boolean isHostingWorld() {
            return hosting;
        }

        @Override
        public int lanPort() {
            return -1;
        }
    }
}
