package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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

    private record Ready(MinecraftBindings bindings) implements BridgeState {
    }

    private record Failed() implements BridgeState {
    }

    private static final Unbound UNBOUND = new Unbound();
    private static final Failed FAILED = new Failed();

    private final VersionProfile profile;
    private final MappingTable mappings;

    private volatile BridgeState state = UNBOUND;

    public MinecraftBridge(VersionProfile profile, MappingTable mappings) {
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
     * The resolved bindings, once the bridge is {@link Ready}. Throws if the bridge is not ready —
     * a programming error (callers gate on {@link #isReady()}/{@link #supports}); this replaces the
     * latent NPE the old nullable {@code bindings} field allowed.
     */
    private MinecraftBindings bindings() {
        if (state instanceof Ready ready) {
            return ready.bindings();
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

    // --- Client + fonts ----------------------------------------------------

    public Object minecraft() throws Exception {
        return bindings().method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
    }

    /** The active font of the running client (the common {@code font(minecraft())}). */
    public Object currentFont() throws Exception {
        return bindings().field(MemberRef.MINECRAFT_FONT).get(minecraft());
    }

    public void execute(Object minecraft, Runnable task) throws Exception {
        bindings().method(MemberRef.MINECRAFT_EXECUTE).invoke(minecraft, task);
    }

    // --- Screen geometry + type checks -------------------------------------

    public int screenWidth(Object screen) throws Exception {
        return (int) bindings().field(MemberRef.SCREEN_WIDTH).get(screen);
    }

    public int screenHeight(Object screen) throws Exception {
        return (int) bindings().field(MemberRef.SCREEN_HEIGHT).get(screen);
    }

    public boolean isTitleScreen(Object screen) {
        return bindings().type(MemberRef.TITLE_SCREEN_CLASS).isInstance(screen);
    }

    public boolean isPauseScreen(Object screen) {
        return bindings().type(MemberRef.PAUSE_SCREEN_CLASS).isInstance(screen);
    }

    // --- Input events (1.21.9+ unified event-object model) -----------------

    /** Whether the version's input-event accessors resolved (the 1.21.9+ records). */
    public boolean supportsInputEvents() {
        return supports(Capability.OVERLAY_INPUT);
    }

    /** Key code out of a {@code KeyEvent}. */
    public int keyEventCode(Object keyEvent) throws Exception {
        return (int) bindings().method(MemberRef.KEY_EVENT_KEY).invoke(keyEvent);
    }

    /** Cursor X out of a {@code MouseButtonEvent}. */
    public double mouseEventX(Object mouseEvent) throws Exception {
        return (double) bindings().field(MemberRef.MOUSE_EVENT_X).get(mouseEvent);
    }

    /** Cursor Y out of a {@code MouseButtonEvent}. */
    public double mouseEventY(Object mouseEvent) throws Exception {
        return (double) bindings().field(MemberRef.MOUSE_EVENT_Y).get(mouseEvent);
    }

    /** Mouse-button index out of a {@code MouseButtonEvent}. */
    public int mouseEventButton(Object mouseEvent) throws Exception {
        return (int) bindings().method(MemberRef.MOUSE_EVENT_BUTTON).invoke(mouseEvent);
    }

    /** Unicode code point out of a {@code CharacterEvent}. */
    public int charEventCodepoint(Object charEvent) throws Exception {
        return (int) bindings().field(MemberRef.CHAR_EVENT_CODEPOINT).get(charEvent);
    }

    // --- Drawing -----------------------------------------------------------

    public void fill(Object guiGraphics, int left, int top, int right, int bottom, int color)
            throws Exception {
        bindings().method(MemberRef.GUI_FILL).invoke(guiGraphics, left, top, right, bottom, color);
    }

    public void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                           boolean shadow) throws Exception {
        bindings().method(MemberRef.GUI_DRAW_STRING).invoke(guiGraphics, font, text, x, y, color, shadow);
    }

    public int fontWidth(Object font, String text) throws Exception {
        return (int) bindings().method(MemberRef.FONT_WIDTH).invoke(font, text);
    }

    private Object literal(String text) throws Exception {
        return bindings().method(MemberRef.COMPONENT_LITERAL).invoke(null, text == null ? "" : text);
    }

    /** Clip subsequent drawing to the given GUI-space rectangle (for scrollable lists). */
    public void enableScissor(Object guiGraphics, int left, int top, int right, int bottom)
            throws Exception {
        bindings().method(MemberRef.GUI_ENABLE_SCISSOR).invoke(guiGraphics, left, top, right, bottom);
    }

    public void disableScissor(Object guiGraphics) throws Exception {
        bindings().method(MemberRef.GUI_DISABLE_SCISSOR).invoke(guiGraphics);
    }

    /** Push a translated pose so subsequent drawing renders {@code z} in front. */
    public void pushZ(Object guiGraphics, double z) throws Exception {
        // The 3D PoseStack Z-layer exists only before 1.21.6. From 1.21.6 GuiGraphics.pose()
        // returns a 2D Matrix3x2fStack with no Z axis; the overlay draws at the render tail so
        // it is already on top, and the pose bindings are absent — the layer raise is a no-op.
        if (!bindings().has(MemberRef.POSE_PUSH)) {
            return;
        }
        Object pose = bindings().method(MemberRef.GUI_POSE).invoke(guiGraphics);
        bindings().method(MemberRef.POSE_PUSH).invoke(pose);
        bindings().method(MemberRef.POSE_TRANSLATE).invoke(pose, 0.0, 0.0, z);
    }

    public void popZ(Object guiGraphics) throws Exception {
        if (!bindings().has(MemberRef.POSE_POP)) {
            return;
        }
        Object pose = bindings().method(MemberRef.GUI_POSE).invoke(guiGraphics);
        bindings().method(MemberRef.POSE_POP).invoke(pose);
    }

    // --- Texture icons (rasterised PNG icons) ------------------------------

    private volatile Object guiTexturedFn;

    public boolean supportsTextureIcons() {
        return supports(Capability.TEXTURE_ICONS);
    }

    /**
     * Decode {@code png}, register it as a runtime GUI texture under
     * {@code loontail_net:<id>} (linear-filtered for smooth scaling) and return its
     * {@code ResourceLocation}, or {@code null} on any failure. Must run on the render
     * thread (it touches the texture manager / GL).
     */
    public Object registerIconTexture(String id, byte[] png) {
        if (!supports(Capability.TEXTURE_ICONS)) {
            return null;
        }
        try {
            Object nativeImage;
            try (java.io.InputStream input = new java.io.ByteArrayInputStream(png)) {
                nativeImage = bindings().method(MemberRef.NATIVE_IMAGE_READ).invoke(null, input);
            }
            Object texture = newDynamicTexture(id, nativeImage);
            if (bindings().has(MemberRef.TEXTURE_SET_FILTER)) {
                // Linear filtering for smooth scaling. Removed in 1.21.11 (GpuSampler era):
                // skipped there, so icons still register and draw, just nearest-filtered.
                bindings().method(MemberRef.TEXTURE_SET_FILTER).invoke(texture, true, false);
            }
            Object location = bindings().method(MemberRef.RESOURCE_LOCATION_OF).invoke(null, "loontail_net", id);
            Object textureManager = bindings().method(MemberRef.MINECRAFT_TEXTURE_MANAGER).invoke(minecraft());
            bindings().method(MemberRef.TEXTURE_MANAGER_REGISTER).invoke(textureManager, location, texture);
            return location;
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("registerIconTexture(" + id + ") failed: " + failure);
            return null;
        }
    }

    /**
     * Construct a {@code DynamicTexture} around {@code nativeImage}, picking the constructor
     * the running version declares: {@code (NativeImage)} on 1.21.4, or {@code (Supplier<String>,
     * NativeImage)} (a debug-label supplier) on 1.21.5 and newer.
     */
    private Object newDynamicTexture(String id, Object nativeImage) throws ReflectiveOperationException {
        Class<?> dynamicTexture = bindings().type(MemberRef.DYNAMIC_TEXTURE_CLASS);
        Class<?> imageType = nativeImage.getClass();
        try {
            java.lang.reflect.Constructor<?> labelled =
                    dynamicTexture.getDeclaredConstructor(java.util.function.Supplier.class, imageType);
            labelled.setAccessible(true);
            java.util.function.Supplier<String> label = () -> "loontail_net/" + id;
            return labelled.newInstance(label, nativeImage);
        } catch (NoSuchMethodException legacy) {
            java.lang.reflect.Constructor<?> bare = dynamicTexture.getDeclaredConstructor(imageType);
            bare.setAccessible(true);
            return bare.newInstance(nativeImage);
        }
    }

    /**
     * Blit a registered icon texture at (x,y), scaling the whole {@code textureSize}²
     * source down to {@code size}², multiplied by ARGB {@code color}. Uses the blit
     * overload with an explicit source region so the icon is scaled, not cropped.
     */
    public void blitIcon(Object guiGraphics, Object location, int x, int y, int size, int textureSize,
                         int color) {
        if (location == null || !supports(Capability.TEXTURE_ICONS)) {
            return;
        }
        // Degrade like the other texture-icon calls (registerIconTexture/drawFace): a blit failure
        // drops only this icon, it must NOT propagate to the overlay's render catch — that would
        // call fail() and permanently disable the whole overlay over a degradable cosmetic.
        try {
            // blit(program, atlas, x, y, uOffset, vOffset, destW, destH, regionW, regionH, texW, texH, color).
            // The first arg selects the textured-GUI render program: a RenderPipeline field on 1.21.6+,
            // or a Function<ResourceLocation,RenderType> built from RenderType.guiTextured before that.
            Object program = bindings().has(MemberRef.RENDER_PIPELINES_GUI_TEXTURED)
                    ? bindings().field(MemberRef.RENDER_PIPELINES_GUI_TEXTURED).get(null)
                    : guiTexturedFn();
            bindings().method(MemberRef.GUI_BLIT).invoke(guiGraphics, program, location,
                    x, y, 0.0f, 0.0f, size, size, textureSize, textureSize, textureSize, textureSize, color);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("blitIcon failed: " + failure);
        }
    }

    /**
     * The {@code Function<ResourceLocation,RenderType>} that {@code GuiGraphics.blit}
     * needs — built once as a real lambda that reflectively calls
     * {@code RenderType.guiTextured} (we can't name the obfuscated type in source).
     */
    private Object guiTexturedFn() {
        Object cached = guiTexturedFn;
        if (cached == null) {
            java.lang.reflect.Method guiTextured = bindings().method(MemberRef.RENDER_TYPE_GUI_TEXTURED);
            cached = (java.util.function.Function<Object, Object>) location -> {
                try {
                    return guiTextured.invoke(null, location);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(failure);
                }
            };
            guiTexturedFn = cached;
        }
        return cached;
    }

    // --- Toasts ------------------------------------------------------------

    /** Show a Minecraft toast (the vanilla periodic-notification toast). */
    public void toast(Object minecraft, String title, String body) throws Exception {
        Object toastManager = bindings().method(MemberRef.MINECRAFT_TOAST_MANAGER).invoke(minecraft);
        Object toastId = bindings().field(MemberRef.TOAST_ID_PERIODIC).get(null);
        bindings().method(MemberRef.TOAST_ADD)
                .invoke(null, toastManager, toastId, literal(title), literal(body));
    }

    // --- UI sound ----------------------------------------------------------

    /** Play the vanilla UI button-click sound. Best-effort; silent if unavailable. */
    public void playClick() {
        if (!supports(Capability.SOUND)) {
            return;
        }
        try {
            Object soundEvent = bindings().field(MemberRef.SOUND_UI_BUTTON_CLICK).get(null);
            Object sound = bindings().method(MemberRef.SIMPLE_SOUND_FOR_UI).invoke(null, soundEvent, 1.0f);
            Object soundManager = bindings().method(MemberRef.MINECRAFT_SOUND_MANAGER).invoke(minecraft());
            bindings().method(MemberRef.SOUND_MANAGER_PLAY).invoke(soundManager, sound);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("playClick failed: " + failure);
        }
    }

    // --- Avatars (skin faces) ----------------------------------------------

    /** Per-key cached skin suppliers for the 1.21.9+ async lookup (see {@link #resolveSkin}). */
    private final Map<Object, Object> skinSuppliers = new ConcurrentHashMap<>();
    private static final Object SELF_SKIN_KEY = new Object();

    /** Draw a player's skin face. No-op (silent) if avatars are unavailable. */
    public void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size) {
        if (!supports(Capability.AVATARS) || uuid == null) {
            return;
        }
        try {
            Object gameProfile = bindings().constructor(MemberRef.GAME_PROFILE_CTOR)
                    .newInstance(uuid, name == null ? "" : name);
            drawSkinFace(guiGraphics, gameProfile, uuid, x, y, size);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("drawFace failed: " + failure);
        }
    }

    /** Draw the local player's own skin face. */
    public void drawSelfFace(Object guiGraphics, int x, int y, int size) {
        if (!supports(Capability.AVATARS)) {
            return;
        }
        try {
            Object gameProfile = bindings().method(MemberRef.MINECRAFT_GAME_PROFILE).invoke(minecraft());
            drawSkinFace(guiGraphics, gameProfile, SELF_SKIN_KEY, x, y, size);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("drawSelfFace failed: " + failure);
        }
    }

    private void drawSkinFace(Object guiGraphics, Object gameProfile, Object cacheKey, int x, int y, int size)
            throws Exception {
        Object skin = resolveSkin(gameProfile, cacheKey);
        if (skin != null) {
            bindings().method(MemberRef.FACE_DRAW).invoke(null, guiGraphics, skin, x, y, size);
        }
    }

    /**
     * The {@code PlayerSkin} for {@code gameProfile}. Pre-1.21.9 this is the synchronous
     * {@code SkinManager.getInsecureSkin}. From 1.21.9 that was removed and skin loading is
     * async: {@code createLookup} returns a {@code Supplier<PlayerSkin>} that yields a default
     * skin until the real one loads, so it never blocks and never returns null. The supplier is
     * cached per key so the lookup is kicked off once, not every frame.
     */
    private Object resolveSkin(Object gameProfile, Object cacheKey) throws Exception {
        Object skinManager = bindings().method(MemberRef.MINECRAFT_SKIN_MANAGER).invoke(minecraft());
        if (!bindings().has(MemberRef.SKIN_CREATE_LOOKUP)) {
            return bindings().method(MemberRef.SKIN_GET_INSECURE).invoke(skinManager, gameProfile);
        }
        Object supplier = skinSuppliers.get(cacheKey);
        if (supplier == null) {
            supplier = bindings().method(MemberRef.SKIN_CREATE_LOOKUP).invoke(skinManager, gameProfile, false);
            if (supplier == null) {
                return null;
            }
            skinSuppliers.put(cacheKey, supplier);
        }
        return ((java.util.function.Supplier<?>) supplier).get();
    }

    // --- Integrated server / auto open-to-LAN ------------------------------

    /** The local integrated (singleplayer) server, or {@code null}. */
    public Object singleplayerServer(Object minecraft) throws Exception {
        return bindings().method(MemberRef.MINECRAFT_SINGLEPLAYER_SERVER).invoke(minecraft);
    }

    /** Whether the integrated server has been opened to LAN. */
    public boolean serverIsPublished(Object server) throws Exception {
        return (boolean) bindings().method(MemberRef.SERVER_IS_PUBLISHED).invoke(server);
    }

    /** The LAN port the integrated server is published on. */
    public int serverPort(Object server) throws Exception {
        return (int) bindings().method(MemberRef.SERVER_GET_PORT).invoke(server);
    }

    /** True once the client world, player and connection are all present. */
    public boolean inWorldReady(Object minecraft) throws Exception {
        return bindings().field(MemberRef.MINECRAFT_LEVEL).get(minecraft) != null
                && bindings().field(MemberRef.MINECRAFT_PLAYER).get(minecraft) != null
                && bindings().method(MemberRef.MINECRAFT_CONNECTION).invoke(minecraft) != null;
    }

    /** Whether the client is currently in a world (has a level loaded). */
    public boolean inWorld(Object minecraft) throws Exception {
        return bindings().field(MemberRef.MINECRAFT_LEVEL).get(minecraft) != null;
    }

    /** Open the world to LAN (the agent-native equivalent of clicking Open to LAN). */
    public boolean publishToLan(Object server, boolean allowCommands) throws Exception {
        Object gameType = bindings().method(MemberRef.SERVER_DEFAULT_GAME_TYPE).invoke(server);
        int port = (int) bindings().method(MemberRef.HTTP_AVAILABLE_PORT).invoke(null);
        return (boolean) bindings().method(MemberRef.SERVER_PUBLISH).invoke(server, gameType, allowCommands, port);
    }

    /**
     * Set the integrated server's authentication mode. {@code online=true} requires
     * authenticated sessions (production); {@code false} allows offline accounts to
     * join (development testing).
     */
    public void setServerOnlineMode(Object server, boolean online) throws Exception {
        bindings().method(MemberRef.SERVER_SET_ONLINE_MODE).invoke(server, online);
    }

    /**
     * The players currently connected to the integrated server, as
     * {@code {name, uuid, op}} triples ({@code op} is {@code "1"} when the player is a
     * world operator, else {@code "0"}). Best-effort and silent: returns an empty list
     * if the world isn't hosting or the server can't be read. Snapshots the player list
     * to avoid a concurrent modification on the server thread.
     */
    public List<String[]> worldPlayers(Object server) {
        List<String[]> players = new ArrayList<>();
        if (server == null || !supports(Capability.WORLD_HOSTING)) {
            return players;
        }
        try {
            Object playerList = bindings().method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            Object raw = bindings().method(MemberRef.PLAYER_LIST_GET_PLAYERS).invoke(playerList);
            if (!(raw instanceof List<?> list)) {
                return players;
            }
            for (Object player : new ArrayList<>(list)) {
                Object principal = opPrincipal(player);
                String name;
                Object id;
                if (bindings().has(MemberRef.PLAYER_NAME_AND_ID)) {
                    // 1.21.9+: read off the Minecraft NameAndId record (mapped accessors). authlib's
                    // GameProfile became a record in 26.x, so getName()/getId() no longer exist there.
                    name = (String) bindings().method(MemberRef.NAME_AND_ID_NAME).invoke(principal);
                    id = bindings().method(MemberRef.NAME_AND_ID_ID).invoke(principal);
                } else {
                    // Pre-1.21.9: the principal is the authlib GameProfile (getName/getId).
                    name = (String) principal.getClass().getMethod("getName").invoke(principal);
                    id = principal.getClass().getMethod("getId").invoke(principal);
                }
                boolean op = (boolean) bindings().method(MemberRef.PLAYER_LIST_IS_OP)
                        .invoke(playerList, principal);
                players.add(new String[]{name, id == null ? null : id.toString(), op ? "1" : "0"});
            }
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("worldPlayers failed: " + failure);
        }
        return players;
    }

    /**
     * Whether the hosted world allows all players to use commands — the vanilla
     * "Allow Cheats" flag (independent of per-player operator status). Best-effort:
     * returns {@code false} if it can't be read.
     */
    public boolean cheatsAllowed(Object server) {
        if (server == null || !supports(Capability.WORLD_HOSTING)) {
            return false;
        }
        try {
            Object playerList = bindings().method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            return (boolean) bindings().method(MemberRef.PLAYER_LIST_IS_ALLOW_COMMANDS).invoke(playerList);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("cheatsAllowed failed: " + failure);
            return false;
        }
    }

    /** Toggle the vanilla "Allow Cheats" flag for the hosted world (best-effort). */
    public void setCheatsAllowed(Object server, boolean allow) {
        if (server == null || !supports(Capability.WORLD_HOSTING)) {
            return;
        }
        try {
            Object playerList = bindings().method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            bindings().method(MemberRef.PLAYER_LIST_SET_ALLOW_COMMANDS).invoke(playerList, allow);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("setCheatsAllowed failed: " + failure);
        }
    }

    /** Grant or revoke operator status for a single connected player (best-effort). */
    public void setPlayerOp(Object server, String uuid, boolean op) {
        Object player = serverPlayer(server, uuid);
        if (player == null) {
            return;
        }
        try {
            Object playerList = bindings().method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            bindings().method(op ? MemberRef.PLAYER_LIST_OP : MemberRef.PLAYER_LIST_DEOP)
                    .invoke(playerList, opPrincipal(player));
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("setPlayerOp failed: " + failure);
        }
    }

    /**
     * The principal {@code PlayerList.op/deop/isOp} expect for {@code player}: a {@code NameAndId}
     * from {@code Player.nameAndId()} on 1.21.9+, or the authlib {@code GameProfile} from
     * {@code getGameProfile()} before that. Both come from the same {@code ServerPlayer}, so the
     * argument type always matches the version's bound op/deop/isOp signature.
     */
    private Object opPrincipal(Object player) throws Exception {
        return bindings().has(MemberRef.PLAYER_NAME_AND_ID)
                ? bindings().method(MemberRef.PLAYER_NAME_AND_ID).invoke(player)
                : bindings().method(MemberRef.PLAYER_GAME_PROFILE).invoke(player);
    }

    /** Disconnect a single connected player from the hosted world (best-effort). */
    public void kickPlayer(Object server, String uuid, String reason) {
        Object player = serverPlayer(server, uuid);
        if (player == null) {
            return;
        }
        try {
            Object connection = bindings().field(MemberRef.SERVER_PLAYER_CONNECTION).get(player);
            bindings().method(MemberRef.CONNECTION_DISCONNECT).invoke(connection, literal(reason));
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("kickPlayer failed: " + failure);
        }
    }

    /** The connected {@code ServerPlayer} for {@code uuid}, or {@code null}. */
    private Object serverPlayer(Object server, String uuid) {
        if (server == null || uuid == null || !supports(Capability.WORLD_HOSTING)) {
            return null;
        }
        try {
            Object playerList = bindings().method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            return bindings().method(MemberRef.PLAYER_LIST_GET_PLAYER).invoke(playerList, UUID.fromString(uuid));
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("serverPlayer lookup failed: " + failure);
            return null;
        }
    }

    // --- Auto Direct-Connect (joining a friend's world) --------------------

    /**
     * Direct-connect Minecraft to {@code address} ({@code 127.0.0.1:<port>}). Must
     * run on the client thread; Minecraft's {@code ConnectScreen} drives the
     * transition from wherever the player currently is.
     */
    public void connectToServer(String address) {
        if (!supports(Capability.AUTO_JOIN)) {
            return;
        }
        try {
            Object minecraft = minecraft();
            Object parent = bindings().field(MemberRef.MINECRAFT_SCREEN).get(minecraft);
            Object serverAddress = bindings().method(MemberRef.ADDRESS_PARSE).invoke(null, address);
            Object serverData = bindings().constructor(MemberRef.SERVER_DATA_CTOR)
                    .newInstance("Loontail Network", address, bindings().field(MemberRef.SERVER_TYPE_OTHER).get(null));
            bindings().method(MemberRef.CONNECT_START)
                    .invoke(null, parent, minecraft, serverAddress, serverData, false, null);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.warn("Auto Direct-Connect to " + address + " failed", failure);
        }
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
     */
    public void requestLeaveWithSave() {
        if (!supports(Capability.AUTO_JOIN)) {
            return;
        }
        try {
            Object minecraft = minecraft();
            execute(minecraft, () -> {
                try {
                    // Halt the integrated server FIRST so it stops + saves (the trigger a bare
                    // disconnect lacks for a LAN-published world — otherwise disconnect()'s teardown
                    // spin-wait waits on a server that never shuts down). Then the terminal disconnect
                    // closes the connection, waits for shutdown, nulls the level, and shows the title.
                    Object server = bindings().method(MemberRef.MINECRAFT_SINGLEPLAYER_SERVER).invoke(minecraft);
                    if (server != null) {
                        bindings().method(MemberRef.MINECRAFT_SERVER_HALT).invoke(server, false);
                    }
                    Object title = bindings().constructor(MemberRef.TITLE_SCREEN_CTOR).newInstance();
                    bindings().method(MemberRef.MINECRAFT_DISCONNECT_SCREEN).invoke(minecraft, title, false);
                } catch (Throwable failure) {
                    AgentLog.RUNTIME.warn("Save-and-leave failed", failure);
                }
            });
        } catch (Throwable failure) {
            AgentLog.RUNTIME.warn("Save-and-leave scheduling failed", failure);
        }
    }

}
