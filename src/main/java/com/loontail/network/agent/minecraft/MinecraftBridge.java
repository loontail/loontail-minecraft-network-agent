package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.ops.AvatarOps;
import com.loontail.network.agent.minecraft.ops.DrawOps;
import com.loontail.network.agent.minecraft.ops.HostOps;
import com.loontail.network.agent.minecraft.ops.IconOps;
import com.loontail.network.agent.minecraft.ops.InputOps;
import com.loontail.network.agent.minecraft.ops.JoinOps;
import com.loontail.network.agent.minecraft.ops.SoundOps;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Reflective facade over Minecraft's obfuscated client classes. The rest of the
 * agent calls these typed helpers — fill a rectangle, draw text, show a toast,
 * open the world to LAN — and never touches reflection or version details
 * directly. Every Minecraft member is referenced through a stable
 * {@link MemberRef} that the active {@link VersionProfile} binds to the installed
 * version (see {@link MinecraftBindings}).
 *
 * <p>Binding happens once, lazily, with the class loader that actually loaded
 * Minecraft (taken from the first {@code Screen} instance). If the mandatory core
 * members fail to bind, the facade marks itself unavailable and the caller disables
 * the in-game UI (logging a warning) — it never opens a window. Optional
 * {@link Capability capabilities} degrade one at a time.
 */
public final class MinecraftBridge implements McClient {

    /**
     * The bridge's single published state. {@code bindings non-null iff ready} is type-enforced:
     * only {@link Ready} carries (non-null) bindings, so an accessor can never dereference a null
     * binding map after a {@link Failed}/{@link Unbound} read. Set once under the {@code synchronized}
     * {@link #tryInit}.
     */
    private sealed interface BridgeState permits Unbound, Ready, Failed {
    }

    private record Unbound() implements BridgeState {
    }

    /**
     * Carries the resolved bindings and the per-{@link com.loontail.network.agent.minecraft.version.FeatureGroup}
     * capability adapters built from them (each over the SAME immutable bindings). The bridge delegates every
     * {@link McClient} call to the owning adapter; the one cross-group method {@link #requestLeaveWithSave()}
     * is coordinated here in the aggregator.
     */
    private record Ready(MinecraftBindings bindings, DrawOps drawOps, InputOps inputOps,
                         SoundOps soundOps, AvatarOps avatarOps, IconOps iconOps,
                         HostOps hostOps, JoinOps joinOps) implements BridgeState {

        Ready(MinecraftBindings bindings) {
            this(bindings, new DrawOps(bindings), new InputOps(bindings), new SoundOps(bindings),
                    new AvatarOps(bindings), new IconOps(bindings), new HostOps(bindings),
                    new JoinOps(bindings));
        }
    }

    private record Failed() implements BridgeState {
    }

    private static final Unbound UNBOUND = new Unbound();
    private static final Failed FAILED = new Failed();

    private final VersionProfile profile;
    private final LoaderNaming mappings;

    private volatile BridgeState state = UNBOUND;

    public MinecraftBridge(VersionProfile profile, LoaderNaming mappings) {
        this.profile = profile;
        this.mappings = mappings;
    }

    /**
     * Test-only seam: build a bridge over prebuilt {@code bindings} as if {@link #tryInit}
     * had already resolved them, so the soft-degrade contract can be driven without a live
     * Minecraft class loader. Production always binds via {@link #tryInit}; {@code profile}
     * and {@code mappings} are unused on this path.
     */
    MinecraftBridge(MinecraftBindings bindings) {
        this.profile = null;
        this.mappings = null;
        this.state = new Ready(bindings);
    }

    /** Resolve all bindings once, using Minecraft's own class loader. */
    @Override
    public synchronized boolean tryInit(ClassLoader minecraftLoader) {
        if (state instanceof Ready) {
            return true;
        }
        if (state instanceof Failed) {
            return false;
        }
        try {
            state = new Ready(MemberResolver.resolve(profile, mappings, minecraftLoader));
            AgentLog.RUNTIME.info("Minecraft UI bridge ready via " + profile.id()
                    + " — capabilities: " + capabilityReport());
            return true;
        } catch (Throwable failure) {
            state = FAILED;
            AgentLog.RUNTIME.warn("Minecraft UI bridge could not bind — in-game UI disabled "
                    + "(no external window will be shown)", failure);
            return false;
        }
    }

    @Override
    public boolean isReady() {
        return state instanceof Ready;
    }

    /** Whether the running version provides {@code capability}. */
    @Override
    public boolean supports(Capability capability) {
        return state instanceof Ready ready && ready.bindings().supports(capability);
    }

    /**
     * The capability adapters, once the bridge is {@link Ready}. Throws if not ready — a programming
     * error (callers gate on {@link #isReady()}/{@link #supports}); this replaces the latent NPE the
     * old nullable {@code bindings} field allowed. Each {@code McClient} method below delegates one
     * call to {@code ready().<group>Ops()}.
     */
    private Ready ready() {
        if (state instanceof Ready ready) {
            return ready;
        }
        throw new IllegalStateException("Minecraft UI bridge is not ready");
    }

    private String capabilityReport() {
        StringBuilder report = new StringBuilder();
        for (Capability capability : Capability.values()) {
            if (report.length() > 0) {
                report.append(' ');
            }
            report.append(capability.name().toLowerCase(Locale.ROOT))
                    .append('=').append(supports(capability) ? "on" : "off");
        }
        return report.toString();
    }

    // Each method below forwards one call to the adapter that owns its FeatureGroup; the lone
    // cross-group method (requestLeaveWithSave) is coordinated by the aggregator at the end.

    // --- Client + fonts ----------------------------------------------------
    public Object minecraft() throws Exception {
        return ready().drawOps().minecraft();
    }

    public Object currentFont() throws Exception {
        return ready().drawOps().currentFont();
    }

    public void execute(Object minecraft, Runnable task) throws Exception {
        ready().drawOps().execute(minecraft, task);
    }

    // --- Screen geometry + type checks -------------------------------------
    public int screenWidth(Object screen) throws Exception {
        return ready().drawOps().screenWidth(screen);
    }

    public int screenHeight(Object screen) throws Exception {
        return ready().drawOps().screenHeight(screen);
    }

    public boolean isTitleScreen(Object screen) {
        return ready().drawOps().isTitleScreen(screen);
    }

    public boolean isPauseScreen(Object screen) {
        return ready().drawOps().isPauseScreen(screen);
    }

    // --- Input events (1.21.9+ unified event-object model) -----------------
    public boolean supportsInputEvents() {
        return ready().inputOps().supportsInputEvents();
    }

    public int keyEventCode(Object keyEvent) throws Exception {
        return ready().inputOps().keyEventCode(keyEvent);
    }

    public double mouseEventX(Object mouseEvent) throws Exception {
        return ready().inputOps().mouseEventX(mouseEvent);
    }

    public double mouseEventY(Object mouseEvent) throws Exception {
        return ready().inputOps().mouseEventY(mouseEvent);
    }

    public int mouseEventButton(Object mouseEvent) throws Exception {
        return ready().inputOps().mouseEventButton(mouseEvent);
    }

    public int charEventCodepoint(Object charEvent) throws Exception {
        return ready().inputOps().charEventCodepoint(charEvent);
    }

    // --- Drawing -----------------------------------------------------------
    public void fill(Object guiGraphics, int left, int top, int right, int bottom, int color)
            throws Exception {
        ready().drawOps().fill(guiGraphics, left, top, right, bottom, color);
    }

    public void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                           boolean shadow) throws Exception {
        ready().drawOps().drawString(guiGraphics, font, text, x, y, color, shadow);
    }

    public int fontWidth(Object font, String text) throws Exception {
        return ready().drawOps().fontWidth(font, text);
    }

    public void enableScissor(Object guiGraphics, int left, int top, int right, int bottom)
            throws Exception {
        ready().drawOps().enableScissor(guiGraphics, left, top, right, bottom);
    }

    public void disableScissor(Object guiGraphics) throws Exception {
        ready().drawOps().disableScissor(guiGraphics);
    }

    public void pushZ(Object guiGraphics, double z) throws Exception {
        ready().drawOps().pushZ(guiGraphics, z);
    }

    public void popZ(Object guiGraphics) throws Exception {
        ready().drawOps().popZ(guiGraphics);
    }

    // --- Texture icons (rasterised PNG icons) ------------------------------
    public boolean supportsTextureIcons() {
        return ready().iconOps().supportsTextureIcons();
    }

    public Object registerIconTexture(String id, byte[] png) {
        return ready().iconOps().registerIconTexture(id, png);
    }

    public void blitIcon(Object guiGraphics, Object location, int x, int y, int size, int textureSize,
                         int color) {
        ready().iconOps().blitIcon(guiGraphics, location, x, y, size, textureSize, color);
    }

    // --- Toasts ------------------------------------------------------------
    public void toast(Object minecraft, String title, String body) throws Exception {
        ready().drawOps().toast(minecraft, title, body);
    }

    // --- UI sound ----------------------------------------------------------
    public void playClick() {
        ready().soundOps().playClick();
    }

    // --- Avatars (skin faces) ----------------------------------------------
    public void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size) {
        ready().avatarOps().drawFace(guiGraphics, uuid, name, x, y, size);
    }

    public void drawSelfFace(Object guiGraphics, int x, int y, int size) {
        ready().avatarOps().drawSelfFace(guiGraphics, x, y, size);
    }

    // --- Integrated server / auto open-to-LAN ------------------------------
    public Object singleplayerServer(Object minecraft) throws Exception {
        return ready().hostOps().singleplayerServer(minecraft);
    }

    public boolean serverIsPublished(Object server) throws Exception {
        return ready().hostOps().serverIsPublished(server);
    }

    public int serverPort(Object server) throws Exception {
        return ready().hostOps().serverPort(server);
    }

    public boolean inWorldReady(Object minecraft) throws Exception {
        return ready().hostOps().inWorldReady(minecraft);
    }

    public boolean inWorld(Object minecraft) throws Exception {
        return ready().hostOps().inWorld(minecraft);
    }

    public boolean publishToLan(Object server, boolean allowCommands) throws Exception {
        return ready().hostOps().publishToLan(server, allowCommands);
    }

    public void setServerOnlineMode(Object server, boolean online) throws Exception {
        ready().hostOps().setServerOnlineMode(server, online);
    }

    public List<String[]> worldPlayers(Object server) {
        return ready().hostOps().worldPlayers(server);
    }

    public boolean cheatsAllowed(Object server) {
        return ready().hostOps().cheatsAllowed(server);
    }

    public void setCheatsAllowed(Object server, boolean allow) {
        ready().hostOps().setCheatsAllowed(server, allow);
    }

    public void setPlayerOp(Object server, String uuid, boolean op) {
        ready().hostOps().setPlayerOp(server, uuid, op);
    }

    public void kickPlayer(Object server, String uuid, String reason) {
        ready().hostOps().kickPlayer(server, uuid, reason);
    }

    // --- Auto Direct-Connect (joining a friend's world) --------------------
    public void connectToServer(String address) {
        ready().joinOps().connectToServer(address);
    }

    /**
     * Save the current world and leave to the title screen — vanilla "Save and Quit to Title"
     * ({@code Minecraft.disconnect(Screen,boolean)}): it closes the connection, the integrated
     * server stops and saves on its own thread, and the method's internal
     * {@code while(!server.isShutdown()) runTick(false)} spin-wait pumps the client loop until
     * teardown completes, then nulls the level.
     *
     * <p><strong>Threading (load-bearing):</strong> call this from a BACKGROUND thread, never the
     * render thread. {@code Minecraft.execute} runs a task inline when invoked on the render thread
     * ({@code scheduleExecutables() == !isSameThread()}), so scheduling from off-thread is what makes
     * the disconnect run as the OUTERMOST render-loop frame (like the vanilla button). Running its
     * spin-wait nested inside the {@code Minecraft.tick()} hook deadlocks the teardown.
     *
     * <p><strong>Cross-group coordination (load-bearing):</strong> this is the one bridge method that
     * spans two optional groups — it halts the INTEGRATED_SERVER singleplayer server (read via
     * {@link HostOps#singleplayerServer}) before the DIRECT_CONNECT terminal disconnect
     * ({@link JoinOps#haltAndLeaveToTitle}). Each adapter stays single-group; the aggregator owns the
     * coordination so neither adapter reaches into the other's refs. The server read stays inside the
     * scheduled task (on the render thread), exactly as before.
     */
    public void requestLeaveWithSave() {
        Ready ready = ready();
        JoinOps joinOps = ready.joinOps();
        if (!joinOps.supportsAutoJoin()) {
            return;
        }
        DrawOps drawOps = ready.drawOps();
        HostOps hostOps = ready.hostOps();
        try {
            Object minecraft = drawOps.minecraft();
            drawOps.execute(minecraft, () -> {
                Object server;
                try {
                    server = hostOps.singleplayerServer(minecraft);
                } catch (Throwable failure) {
                    AgentLog.RUNTIME.warn("Save-and-leave failed", failure);
                    return;
                }
                joinOps.haltAndLeaveToTitle(minecraft, server);
            });
        } catch (Throwable failure) {
            AgentLog.RUNTIME.warn("Save-and-leave scheduling failed", failure);
        }
    }

}
