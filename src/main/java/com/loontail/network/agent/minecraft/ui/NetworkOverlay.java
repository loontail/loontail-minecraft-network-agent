package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.Lang;
import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.core.api.Dtos;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The in-game Loontail Network overlay — a dark, Minecraft-native UI drawn on top of
 * the title/pause screens. A compact entry bar (user chip + notifications + world
 * settings) opens centred {@link OverlayModal}s. Everything is drawn by the agent
 * through a {@link Canvas} (no vanilla widgets), raised above the menu's draw layer,
 * and driven by the injected render/input hooks — so it owns its z-order, dark
 * {@link Theme}, adaptive layout, and hover/focus states.
 *
 * <p>Immediate mode: it renders every frame from the live {@link NetworkData} and
 * rebuilds a list of {@link Hotspot}s; clicks hit-test against them. All of this runs
 * on the render thread; only {@link NetworkData} is shared with network threads (and
 * is {@code volatile}). If rendering ever fails it disables itself — never a window.
 */
public final class NetworkOverlay implements NetworkUi, ModalActions {

    enum ModalKind { NONE, FRIENDS, ACTIVITY, WORLD }

    private record Hotspot(Rect bounds, boolean enabled, Runnable onClick) {
    }

    private static final double LAYER_Z = 400.0;

    private final McClient bridge;
    private final NetworkData data;
    private final Toasts toasts;
    private final Icons icons;
    private final EntryBar entryBar;
    private final ModalShell modalShell;
    private final WorldControls world;

    // why: the overlay is built on the premain thread before the network graph exists, so the
    // orchestrator port is attached once the composition root has wired it (preserving the prior
    // "null until bootstrap completes" availability — the UI no longer reaches a static UP).
    private volatile NetworkUiPort port;

    private volatile boolean failed;

    private ModalKind modal = ModalKind.NONE;
    private Rect modalPanel = new Rect(0, 0, 0, 0);
    private final List<Hotspot> hotspots = new ArrayList<>();
    private final Widgets.Scroll scrollState = new Widgets.Scroll();
    private Widgets widgets;
    private int mouseX = -1;
    private int mouseY = -1;
    private boolean searchFocused;

    public NetworkOverlay(McClient bridge) {
        this.bridge = bridge;
        this.data = new NetworkData();
        this.toasts = new Toasts(bridge);
        this.icons = new Icons(bridge);
        this.entryBar = new EntryBar(this, icons);
        this.modalShell = new ModalShell(this, icons);
        this.world = new WorldControls(bridge, this);
    }

    private boolean ourScreen(Object screen) {
        return bridge.isTitleScreen(screen) || bridge.isPauseScreen(screen);
    }

    // --- Render (render thread) --------------------------------------------

    public void onRender(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        // Bridge-init is owned by the dispatcher (driven at the first render-enter using Minecraft's
        // own loader); here we only consume the already-or-pending-ready bridge — no per-frame
        // tryInit re-check (ADR-0017).
        if (failed || !bridge.isReady() || !ourScreen(screen)) {
            return;
        }
        try {
            toasts.flush();
            int screenWidth = bridge.screenWidth(screen);
            int screenHeight = bridge.screenHeight(screen);
            Surface canvas = new Canvas(bridge, guiGraphics, bridge.currentFont(), screenWidth, screenHeight);
            hotspots.clear();
            this.mouseX = mouseX;
            this.mouseY = mouseY;
            this.widgets = new Widgets(canvas, mouseX, mouseY, this::addHotspot, icons, scrollState);

            canvas.pushLayer(LAYER_Z);
            try {
                if (modal == ModalKind.NONE) {
                    entryBar.draw(canvas);
                } else {
                    modalPanel = modalShell.draw(widgets, modal);
                }
            } finally {
                canvas.popLayer();
            }
        } catch (Throwable failure) {
            fail("onRender", failure);
        }
    }

    // --- Hotspots (package-private: used by the entry bar) -----------------

    boolean hover(Rect bounds) {
        return bounds.contains(mouseX, mouseY);
    }

    void addHotspot(Rect bounds, boolean enabled, Runnable onClick) {
        hotspots.add(new Hotspot(bounds, enabled, onClick));
    }

    // --- Input (render thread) ---------------------------------------------

    public boolean onMouseClick(Object screen, double clickX, double clickY, int button) {
        if (failed || !bridge.isReady() || !ourScreen(screen)) {
            return false;
        }
        searchFocused = false;
        for (int i = hotspots.size() - 1; i >= 0; i--) {
            Hotspot hotspot = hotspots.get(i);
            if (hotspot.enabled() && hotspot.bounds().contains(clickX, clickY)) {
                bridge.playClick();
                guarded(hotspot.onClick());
                return true;
            }
        }
        if (modal != ModalKind.NONE) {
            if (!modalPanel.contains(clickX, clickY)) {
                bridge.playClick();
                close(); // click outside the panel closes
            }
            return true; // consume all clicks while a modal is open
        }
        return false;
    }

    public boolean onMouseScroll(Object screen, double mx, double my, double scrollX, double scrollY) {
        if (failed || !bridge.isReady() || !ourScreen(screen) || modal == ModalKind.NONE) {
            return false;
        }
        scrollState.scrollBy((int) Math.signum(scrollY) * Theme.ROW_H);
        return true;
    }

    public boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
        if (failed || !bridge.isReady() || !ourScreen(screen) || modal == ModalKind.NONE) {
            return false;
        }
        if (keyCode == 256) { // ESC
            if (searchFocused) {
                searchFocused = false;
            } else {
                close();
            }
            return true;
        }
        if (searchFocused && modal == ModalKind.FRIENDS) {
            if (keyCode == 259 && data.query != null && !data.query.isEmpty()) { // backspace
                data.backspaceQuery();
                search();
                return true;
            }
            if (keyCode == 257 || keyCode == 335) { // enter
                search();
                return true;
            }
        }
        return false;
    }

    public boolean onCharTyped(Object screen, char codePoint, int modifiers) {
        if (failed || !bridge.isReady() || !ourScreen(screen) || !searchFocused
                || modal != ModalKind.NONE && modal != ModalKind.FRIENDS) {
            return false;
        }
        if (modal == ModalKind.FRIENDS && codePoint >= ' ' && (data.query == null
                || data.query.length() < 32)) {
            data.appendQueryChar(codePoint);
            search();
            return true;
        }
        return false;
    }

    // The 1.21.9+ input model delivers a single event record; read the values back off
    // it and reuse the primitive handlers above, so the overlay logic stays version-agnostic.

    public boolean onKeyPressEvent(Object screen, Object keyEvent) throws Exception {
        if (failed || !bridge.isReady() || !bridge.supportsInputEvents()) {
            return false;
        }
        return onKeyPress(screen, bridge.keyEventCode(keyEvent), 0, 0);
    }

    public boolean onMouseClickEvent(Object screen, Object mouseEvent) throws Exception {
        if (failed || !bridge.isReady() || !bridge.supportsInputEvents()) {
            return false;
        }
        return onMouseClick(screen, bridge.mouseEventX(mouseEvent), bridge.mouseEventY(mouseEvent),
                bridge.mouseEventButton(mouseEvent));
    }

    public boolean onCharTypedEvent(Object screen, Object charEvent) throws Exception {
        if (failed || !bridge.isReady() || !bridge.supportsInputEvents()) {
            return false;
        }
        return onCharTyped(screen, (char) bridge.charEventCodepoint(charEvent), 0);
    }

    // --- State (package-private where the modals need it) ------------------

    void openModal(ModalKind kind) {
        modal = kind;
        scrollState.reset();
        searchFocused = false;
        if (kind != ModalKind.NONE) {
            reload();
        }
    }

    void close() {
        openModal(ModalKind.NONE);
    }

    NetworkData data() {
        return data;
    }

    /** Wire the orchestrator data/action port once the composition root has built it. */
    public void attachPort(NetworkUiPort port) {
        this.port = port;
    }

    AgentRuntime network() {
        NetworkUiPort current = port;
        return current != null ? current.runtime() : null;
    }

    /** The world session the player is joined into (a friend's world), or {@code null}. */
    UUID joinedWorldSessionId() {
        NetworkUiPort current = port;
        return current != null ? current.joinedWorldSessionId() : null;
    }

    /** Whether the joined world lets the player invite their own friends. */
    boolean joinedWorldAllowsFriendInvites() {
        NetworkUiPort current = port;
        return current != null && current.joinedWorldAllowsFriendInvites();
    }

    boolean hostingNow() {
        AgentRuntime network = network();
        return network != null && network.presence().isHostingWorld();
    }

    /** The world-management controller (player list, cheats, op/kick) for the hosted world. */
    @Override
    public WorldControls world() {
        return world;
    }

    /**
     * Project the live controller state into the immutable {@link ModalView} the modals render
     * from (ADR-0018). The host-world player snapshot is read ONCE here (not per friend row,
     * audit mc-ui-overlay#51) and the invite target is resolved once; the modals read these
     * facts off the view-model and never reach back into the controller.
     */
    ModalView buildModalView() {
        AgentRuntime network = network();
        boolean hosting = network != null && network.presence().isHostingWorld();
        List<String[]> players = hosting ? world.worldPlayers() : List.of();
        java.util.Set<String> playerNames = new java.util.HashSet<>();
        for (String[] player : players) {
            playerNames.add(player[0]);
        }
        return new ModalView(network, data, selfName(), authenticated(network), hosting,
                network != null && network.presence().isJoinable(), friendOfFriendOn(network),
                world.cheatsAllowed(), searchFocused, inviteWorld(network), joinedWorldSessionId(),
                playerNames, players, network != null ? network.localIdentity() : null, this);
    }

    private static boolean authenticated(AgentRuntime network) {
        return network != null && network.session().isAuthenticated();
    }

    private static boolean friendOfFriendOn(AgentRuntime network) {
        if (network == null) {
            return false;
        }
        Dtos.WorldSessionDto world = network.presence().currentWorld();
        return world != null && "friends_of_friends".equals(world.invitePolicyOrDefault());
    }

    private UUID inviteWorld(AgentRuntime network) {
        if (network == null) {
            return null;
        }
        if (network.presence().isHostingWorld()) {
            return network.presence().currentWorldSessionId();
        }
        if (joinedWorldAllowsFriendInvites()) {
            return joinedWorldSessionId();
        }
        return null;
    }

    String selfName() {
        AgentRuntime network = network();
        if (network != null) {
            Dtos.UserDto self = network.session().currentUser();
            if (self != null && self.username() != null) {
                return self.username();
            }
        }
        return "Loontail";
    }

    @Override
    public void reload() {
        data.load(network());
        if (UiText.trimmedQuery(data.query).length() >= 2) {
            search();
        }
    }

    void search() {
        AgentRuntime network = network();
        String query = UiText.trimmedQuery(data.query);
        if (network == null || query.length() < 2) {
            data.clearSearchResults();
            return;
        }
        network.api().searchUsers(query).whenComplete((results, error) ->
                data.setSearchResults(error == null ? results : List.of()));
    }

    @Override
    public void runAndReload(java.util.concurrent.CompletableFuture<?> future) {
        future.whenComplete((result, error) -> reload());
    }

    @Override
    public void connect(Dtos.JoinTicketDto ticket, String label) {
        NetworkUiPort current = port;
        if (current != null && ticket != null) {
            current.requestConnect(ticket, label);
        }
    }

    @Override
    public void info(String title, String body) {
        toasts.enqueue(title, body);
    }

    @Override
    public void focusSearch() {
        searchFocused = true;
    }

    private void guarded(Runnable action) {
        try {
            action.run();
        } catch (Throwable failure) {
            AgentLog.UI.debug("UI action error: " + failure);
        }
    }

    private void fail(String where, Throwable failure) {
        failed = true;
        AgentLog.UI.warn("In-game overlay " + where + " failed; disabling UI (no window shown)", failure);
    }

    // --- NetworkUi (any thread) --------------------------------------------

    @Override
    public void onConnected(String username) {
        reload();
    }

    @Override
    public void onConnecting() {
    }

    @Override
    public void refresh() {
        reload();
    }

    @Override
    public void toast(String title, String body) {
        toasts.enqueue(title, body);
    }

    @Override
    public void toastError(Throwable error) {
        toasts.enqueue(Lang.t("loontail.network.toast.error"), UiText.errorMessage(error));
    }

    @Override
    public void clearPendingJoins() {
        data.pendingJoinWorlds.clear();
    }

    @Override
    public void showJoinReady(String label, String address, UUID worldSessionId) {
        toasts.enqueue(Lang.t("loontail.network.toast.join_accepted"), address);
    }

    @Override
    public void hostingChanged() {
    }
}
