package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.util.ArrayList;
import java.util.List;

import static com.loontail.network.agent.minecraft.version.FeatureGroup.AVATARS;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.CORE;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.DIRECT_CONNECT;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.INTEGRATED_SERVER;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.SOUND;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.TEXTURE_ICONS;
import static com.loontail.network.agent.minecraft.version.MemberBinding.clazz;
import static com.loontail.network.agent.minecraft.version.MemberBinding.constructor;
import static com.loontail.network.agent.minecraft.version.MemberBinding.field;
import static com.loontail.network.agent.minecraft.version.MemberBinding.method;
import static com.loontail.network.agent.minecraft.version.MemberBinding.unmappedMethod;

/**
 * The binding table for modern Minecraft (1.20.2 and newer), the era of
 * {@code GuiGraphics}, the {@code Button.Builder} API, {@code PlayerSkin} faces and
 * the {@code renderBackground(GuiGraphics,int,int,float)} signature. This is the
 * agent's primary target and the family it has been verified against (1.21.4).
 *
 * <p>It claims everything from 1.20.2 upward so that future patches and releases
 * are picked up automatically — a new {@code 1.21.x} or {@code 1.22} works with no
 * code change unless a signature actually drifts, in which case a narrower profile
 * is added beside this one (see {@link VersionProfile}). One known seam: the
 * {@link FeatureGroup#DIRECT_CONNECT} signature includes the {@code TransferState}
 * parameter that {@code ConnectScreen.startConnecting} gained in 1.20.5, so on
 * 1.20.2–1.20.4 that one group degrades to manual Direct Connect while everything
 * else keeps working.
 *
 * <h2>Composition</h2>
 * The binding table and the hook list are assembled from one protected fragment
 * method per {@link FeatureGroup} (plus {@link #inputBindings()}, empty on the
 * primitive-input era, and the render/tick/input hook fragments). A narrower
 * profile for a newer window extends this class and overrides <em>only</em> the
 * fragment(s) whose signatures drifted — see {@link Profile_1_21_9}. The
 * final {@link #bindings()}/{@link #hooks()} concatenate the fragments, so the
 * resolver, the verifier and the bridge never see the seam.
 */
// why: this class is the extension base for every newer-window profile (D-addprofile, ADR-0021).
// A narrower profile overrides ONLY the protected fragment(s) whose signatures drifted; the
// override points are the drawing-API name seams (guiGraphicsClass/drawStringMethodName/
// renderMethodName/faceRendererClass/faceDrawMethodName) and the binding/hook fragments
// (coreBindings/poseBindings/inputBindings/avatarBindings/integratedServerBindings/
// textureIconBindings/soundBindings/directConnectBindings; renderHooks/tickHooks/inputHooks).
// bindings()/hooks() are final so subclasses cannot reorder the assembly.
public class Profile_1_20_2 implements VersionProfile {

    protected static final String MINECRAFT = "net.minecraft.client.Minecraft";
    protected static final String SCREEN = "net.minecraft.client.gui.screens.Screen";
    protected static final String TITLE_SCREEN = "net.minecraft.client.gui.screens.TitleScreen";
    protected static final String PAUSE_SCREEN = "net.minecraft.client.gui.screens.PauseScreen";
    protected static final String GUI_GRAPHICS = "net.minecraft.client.gui.GuiGraphics";
    protected static final String FONT = "net.minecraft.client.gui.Font";
    protected static final String COMPONENT = "net.minecraft.network.chat.Component";
    protected static final String SYSTEM_TOAST = "net.minecraft.client.gui.components.toasts.SystemToast";
    protected static final String TOAST_MANAGER =
            "net.minecraft.client.gui.components.toasts.ToastManager";
    protected static final String TOAST_ID =
            "net.minecraft.client.gui.components.toasts.SystemToast$SystemToastId";
    protected static final String SKIN_MANAGER = "net.minecraft.client.resources.SkinManager";
    protected static final String FACE_RENDERER = "net.minecraft.client.gui.components.PlayerFaceRenderer";
    protected static final String PLAYER_SKIN = "net.minecraft.client.resources.PlayerSkin";
    protected static final String GAME_PROFILE = "com.mojang.authlib.GameProfile";
    protected static final String MINECRAFT_SERVER = "net.minecraft.server.MinecraftServer";
    protected static final String GAME_TYPE = "net.minecraft.world.level.GameType";
    protected static final String PLAYER_LIST = "net.minecraft.server.players.PlayerList";
    protected static final String PLAYER = "net.minecraft.world.entity.player.Player";
    protected static final String SERVER_PLAYER = "net.minecraft.server.level.ServerPlayer";
    protected static final String SERVER_COMMON_PACKET_LISTENER =
            "net.minecraft.server.network.ServerCommonPacketListenerImpl";
    protected static final String HTTP_UTIL = "net.minecraft.util.HttpUtil";
    protected static final String CONNECT_SCREEN = "net.minecraft.client.gui.screens.ConnectScreen";
    protected static final String SERVER_ADDRESS = "net.minecraft.client.multiplayer.resolver.ServerAddress";
    protected static final String SERVER_DATA = "net.minecraft.client.multiplayer.ServerData";
    protected static final String SERVER_DATA_TYPE = "net.minecraft.client.multiplayer.ServerData$Type";
    protected static final String TRANSFER_STATE = "net.minecraft.client.multiplayer.TransferState";
    protected static final String POSE_STACK = "com.mojang.blaze3d.vertex.PoseStack";
    protected static final String CONTAINER_EVENT_HANDLER =
            "net.minecraft.client.gui.components.events.ContainerEventHandler";
    protected static final String ABSTRACT_CONTAINER_EVENT_HANDLER =
            "net.minecraft.client.gui.components.events.AbstractContainerEventHandler";
    // The ROOT interfaces that first declare the hooked render/input methods. Fabric/Quilt intermediary
    // records an override's mapping on the interface that declares it (not on the concrete subclass), and
    // Mojang obfuscation gives the override the SAME name as the interface method — so resolving a hook's
    // method NAME here resolves identically on vanilla (obf), Fabric (intermediary) and 26.1+ (identity).
    protected static final String RENDERABLE = "net.minecraft.client.gui.components.Renderable";
    protected static final String GUI_EVENT_LISTENER =
            "net.minecraft.client.gui.components.events.GuiEventListener";
    protected static final String SOUND_MANAGER = "net.minecraft.client.sounds.SoundManager";
    protected static final String SOUND_INSTANCE = "net.minecraft.client.resources.sounds.SoundInstance";
    protected static final String SIMPLE_SOUND_INSTANCE =
            "net.minecraft.client.resources.sounds.SimpleSoundInstance";
    protected static final String SOUND_EVENTS = "net.minecraft.sounds.SoundEvents";
    protected static final String HOLDER = "net.minecraft.core.Holder";
    protected static final String NATIVE_IMAGE = "com.mojang.blaze3d.platform.NativeImage";
    protected static final String DYNAMIC_TEXTURE = "net.minecraft.client.renderer.texture.DynamicTexture";
    protected static final String ABSTRACT_TEXTURE = "net.minecraft.client.renderer.texture.AbstractTexture";
    protected static final String TEXTURE_MANAGER = "net.minecraft.client.renderer.texture.TextureManager";
    protected static final String RESOURCE_LOCATION = "net.minecraft.resources.ResourceLocation";
    protected static final String RENDER_TYPE = "net.minecraft.client.renderer.RenderType";

    @Override
    public String id() {
        return "1.20.2+";
    }

    @Override
    public boolean supports(McVersion version) {
        return version.isAtLeast(20, 2);
    }

    // --- Drawing-API seams ----------------------------------------------------
    // The immediate-mode drawing class and a few method names were renamed when 26.1 moved to the
    // render-state extraction model (GuiGraphics -> GuiGraphicsExtractor, drawString -> text,
    // Screen.render -> extractRenderState, PlayerFaceRenderer.draw -> PlayerFaceExtractor.extract...).
    // The signatures are otherwise identical, so the obfuscated 1.20.2-1.21.11 era and the
    // deobfuscated 26.1 era differ only in these names; Profile_26_1 overrides them.

    /** The immediate-mode drawing surface class ({@code GuiGraphics}; {@code GuiGraphicsExtractor} on 26.1+). */
    protected String guiGraphicsClass() {
        return GUI_GRAPHICS;
    }

    /** {@code GuiGraphics.drawString} ({@code text} on 26.1+). */
    protected String drawStringMethodName() {
        return "drawString";
    }

    /** The screen method the overlay draws at ({@code render}; {@code extractRenderState} on 26.1+). */
    protected String renderMethodName() {
        return "render";
    }

    /** The static player-face renderer class ({@code PlayerFaceRenderer}; {@code PlayerFaceExtractor} on 26.1+). */
    protected String faceRendererClass() {
        return FACE_RENDERER;
    }

    /** {@code PlayerFaceRenderer.draw} ({@code PlayerFaceExtractor.extractRenderState} on 26.1+). */
    protected String faceDrawMethodName() {
        return "draw";
    }

    @Override
    public final List<MemberBinding> bindings() {
        List<MemberBinding> all = new ArrayList<>();
        all.addAll(coreBindings());
        all.addAll(poseBindings());
        all.addAll(inputBindings());
        all.addAll(avatarBindings());
        all.addAll(integratedServerBindings());
        all.addAll(textureIconBindings());
        all.addAll(soundBindings());
        all.addAll(directConnectBindings());
        return List.copyOf(all);
    }

    /** Panel drawing primitives, the client handle, fonts and toasts. Mandatory. */
    protected List<MemberBinding> coreBindings() {
        return List.of(
                // --- Classes referenced directly ----------------------------
                clazz(MemberRef.TITLE_SCREEN_CLASS, CORE, TITLE_SCREEN),
                clazz(MemberRef.PAUSE_SCREEN_CLASS, CORE, PAUSE_SCREEN),

                // --- Core: client, drawing, toasts --------------------------
                method(MemberRef.MINECRAFT_GET_INSTANCE, CORE, MINECRAFT, "getInstance()"),
                unmappedMethod(MemberRef.MINECRAFT_EXECUTE, CORE, MINECRAFT, "execute(java.lang.Runnable)"),
                method(MemberRef.MINECRAFT_TOAST_MANAGER, CORE, MINECRAFT, "getToastManager()"),
                field(MemberRef.MINECRAFT_FONT, CORE, MINECRAFT, "font"),
                field(MemberRef.SCREEN_WIDTH, CORE, SCREEN, "width"),
                field(MemberRef.SCREEN_HEIGHT, CORE, SCREEN, "height"),
                method(MemberRef.GUI_FILL, CORE, guiGraphicsClass(), "fill(int,int,int,int,int)"),
                method(MemberRef.GUI_DRAW_STRING, CORE, guiGraphicsClass(),
                        drawStringMethodName() + "(" + FONT + ",java.lang.String,int,int,int,boolean)"),
                method(MemberRef.GUI_ENABLE_SCISSOR, CORE, guiGraphicsClass(), "enableScissor(int,int,int,int)"),
                method(MemberRef.GUI_DISABLE_SCISSOR, CORE, guiGraphicsClass(), "disableScissor()"),
                method(MemberRef.FONT_WIDTH, CORE, FONT, "width(java.lang.String)"),
                method(MemberRef.COMPONENT_LITERAL, CORE, COMPONENT, "literal(java.lang.String)"),
                method(MemberRef.TOAST_ADD, CORE, SYSTEM_TOAST,
                        "add(" + TOAST_MANAGER + "," + TOAST_ID + "," + COMPONENT + "," + COMPONENT + ")"),
                field(MemberRef.TOAST_ID_PERIODIC, CORE, TOAST_ID, "PERIODIC_NOTIFICATION"));
    }

    /**
     * The {@code GuiGraphics.pose()} z-layer push/pop (mandatory, CORE). Pre-1.21.6 the GUI pose
     * is a 3D {@code PoseStack} whose Z translation raises the draw layer. From 1.21.6 {@code pose()}
     * returns a 2D {@code Matrix3x2fStack} with no Z axis, so a newer profile overrides this to empty
     * and the bridge skips the layer raise (the overlay already draws on top, at the render tail).
     */
    protected List<MemberBinding> poseBindings() {
        return List.of(
                method(MemberRef.GUI_POSE, CORE, GUI_GRAPHICS, "pose()"),
                method(MemberRef.POSE_PUSH, CORE, POSE_STACK, "pushPose()"),
                method(MemberRef.POSE_POP, CORE, POSE_STACK, "popPose()"),
                method(MemberRef.POSE_TRANSLATE, CORE, POSE_STACK, "translate(double,double,double)"));
    }

    /**
     * Accessors for the version's input objects. Empty on the pre-1.21.9 primitive
     * input model (the values arrive as method parameters and need no binding); a
     * newer profile overrides this to read the click/key/char records.
     */
    protected List<MemberBinding> inputBindings() {
        return List.of();
    }

    /** Player skin-face avatars. */
    protected List<MemberBinding> avatarBindings() {
        return List.of(
                method(MemberRef.MINECRAFT_SKIN_MANAGER, AVATARS, MINECRAFT, "getSkinManager()"),
                method(MemberRef.MINECRAFT_GAME_PROFILE, AVATARS, MINECRAFT, "getGameProfile()"),
                method(MemberRef.SKIN_GET_INSECURE, AVATARS, SKIN_MANAGER,
                        "getInsecureSkin(" + GAME_PROFILE + ")"),
                method(MemberRef.FACE_DRAW, AVATARS, faceRendererClass(),
                        faceDrawMethodName() + "(" + guiGraphicsClass() + "," + PLAYER_SKIN + ",int,int,int)"),
                constructor(MemberRef.GAME_PROFILE_CTOR, AVATARS, GAME_PROFILE,
                        "<init>(java.util.UUID,java.lang.String)"));
    }

    /** Reading/opening the integrated server to LAN, hosting and operator controls. */
    protected List<MemberBinding> integratedServerBindings() {
        return serverBindings(GAME_PROFILE, false);
    }

    /**
     * The integrated-server bindings, parameterised by the operator principal type:
     * {@code com.mojang.authlib.GameProfile} before 1.21.9, or
     * {@code net.minecraft.server.players.NameAndId} from 1.21.9 (where
     * {@code PlayerList.op/deop/isOp} switched argument and {@code Player.nameAndId()} appeared).
     * Everything else — publishing to LAN, the player roster, cheats — is unchanged across the era.
     *
     * @param opPrincipal Mojmap class {@code op/deop/isOp} take
     * @param nameAndId   whether to also bind {@code Player.nameAndId()} (the 1.21.9+ principal source)
     */
    protected final List<MemberBinding> serverBindings(String opPrincipal, boolean nameAndId) {
        List<MemberBinding> bindings = new ArrayList<>(List.of(
                method(MemberRef.MINECRAFT_SINGLEPLAYER_SERVER, INTEGRATED_SERVER, MINECRAFT,
                        "getSingleplayerServer()"),
                method(MemberRef.MINECRAFT_CONNECTION, INTEGRATED_SERVER, MINECRAFT, "getConnection()"),
                field(MemberRef.MINECRAFT_LEVEL, INTEGRATED_SERVER, MINECRAFT, "level"),
                field(MemberRef.MINECRAFT_PLAYER, INTEGRATED_SERVER, MINECRAFT, "player"),
                // isPublished/getPort/publishServer are declared on MinecraftServer (IntegratedServer
                // only inherits them); Mojang's client.txt and Fabric's intermediary both record them
                // there, so the name MUST be looked up on MinecraftServer, not the IntegratedServer
                // subclass — the reflective resolver still invokes them on the IntegratedServer instance.
                method(MemberRef.SERVER_IS_PUBLISHED, INTEGRATED_SERVER, MINECRAFT_SERVER,
                        "isPublished()"),
                method(MemberRef.SERVER_GET_PORT, INTEGRATED_SERVER, MINECRAFT_SERVER, "getPort()"),
                method(MemberRef.SERVER_PUBLISH, INTEGRATED_SERVER, MINECRAFT_SERVER,
                        "publishServer(" + GAME_TYPE + ",boolean,int)"),
                method(MemberRef.SERVER_DEFAULT_GAME_TYPE, INTEGRATED_SERVER, MINECRAFT_SERVER,
                        "getDefaultGameType()"),
                method(MemberRef.SERVER_SET_ONLINE_MODE, INTEGRATED_SERVER, MINECRAFT_SERVER,
                        "setUsesAuthentication(boolean)"),
                method(MemberRef.SERVER_PLAYER_LIST, INTEGRATED_SERVER, MINECRAFT_SERVER, "getPlayerList()"),
                method(MemberRef.PLAYER_LIST_GET_PLAYERS, INTEGRATED_SERVER, PLAYER_LIST, "getPlayers()"),
                method(MemberRef.PLAYER_LIST_GET_PLAYER, INTEGRATED_SERVER, PLAYER_LIST,
                        "getPlayer(java.util.UUID)"),
                method(MemberRef.PLAYER_LIST_OP, INTEGRATED_SERVER, PLAYER_LIST, "op(" + opPrincipal + ")"),
                method(MemberRef.PLAYER_LIST_DEOP, INTEGRATED_SERVER, PLAYER_LIST,
                        "deop(" + opPrincipal + ")"),
                method(MemberRef.PLAYER_LIST_IS_OP, INTEGRATED_SERVER, PLAYER_LIST,
                        "isOp(" + opPrincipal + ")"),
                method(MemberRef.PLAYER_LIST_IS_ALLOW_COMMANDS, INTEGRATED_SERVER, PLAYER_LIST,
                        "isAllowCommandsForAllPlayers()"),
                method(MemberRef.PLAYER_LIST_SET_ALLOW_COMMANDS, INTEGRATED_SERVER, PLAYER_LIST,
                        "setAllowCommandsForAllPlayers(boolean)"),
                method(MemberRef.PLAYER_GAME_PROFILE, INTEGRATED_SERVER, PLAYER, "getGameProfile()"),
                field(MemberRef.SERVER_PLAYER_CONNECTION, INTEGRATED_SERVER, SERVER_PLAYER, "connection"),
                method(MemberRef.CONNECTION_DISCONNECT, INTEGRATED_SERVER, SERVER_COMMON_PACKET_LISTENER,
                        "disconnect(" + COMPONENT + ")"),
                method(MemberRef.HTTP_AVAILABLE_PORT, INTEGRATED_SERVER, HTTP_UTIL, "getAvailablePort()")));
        if (nameAndId) {
            bindings.add(method(MemberRef.PLAYER_NAME_AND_ID, INTEGRATED_SERVER, PLAYER, "nameAndId()"));
            // Read the roster name/uuid off the Minecraft-side NameAndId record rather than the
            // authlib GameProfile, whose accessors became record-style (name()/id()) in 26.x.
            bindings.add(method(MemberRef.NAME_AND_ID_NAME, INTEGRATED_SERVER, opPrincipal, "name()"));
            bindings.add(method(MemberRef.NAME_AND_ID_ID, INTEGRATED_SERVER, opPrincipal, "id()"));
        }
        return List.copyOf(bindings);
    }

    /** Rasterised PNG icon textures drawn via {@code GuiGraphics.blit}. */
    protected List<MemberBinding> textureIconBindings() {
        return List.of(
                method(MemberRef.MINECRAFT_TEXTURE_MANAGER, TEXTURE_ICONS, MINECRAFT, "getTextureManager()"),
                method(MemberRef.NATIVE_IMAGE_READ, TEXTURE_ICONS, NATIVE_IMAGE, "read(java.io.InputStream)"),
                clazz(MemberRef.DYNAMIC_TEXTURE_CLASS, TEXTURE_ICONS, DYNAMIC_TEXTURE),
                method(MemberRef.TEXTURE_SET_FILTER, TEXTURE_ICONS, ABSTRACT_TEXTURE, "setFilter(boolean,boolean)"),
                method(MemberRef.TEXTURE_MANAGER_REGISTER, TEXTURE_ICONS, TEXTURE_MANAGER,
                        "register(" + RESOURCE_LOCATION + "," + ABSTRACT_TEXTURE + ")"),
                method(MemberRef.RESOURCE_LOCATION_OF, TEXTURE_ICONS, RESOURCE_LOCATION,
                        "fromNamespaceAndPath(java.lang.String,java.lang.String)"),
                method(MemberRef.RENDER_TYPE_GUI_TEXTURED, TEXTURE_ICONS, RENDER_TYPE,
                        "guiTextured(" + RESOURCE_LOCATION + ")"),
                method(MemberRef.GUI_BLIT, TEXTURE_ICONS, guiGraphicsClass(),
                        "blit(java.util.function.Function," + RESOURCE_LOCATION
                                + ",int,int,float,float,int,int,int,int,int,int,int)"));
    }

    /** The vanilla UI click sound on button presses. */
    protected List<MemberBinding> soundBindings() {
        return List.of(
                method(MemberRef.MINECRAFT_SOUND_MANAGER, SOUND, MINECRAFT, "getSoundManager()"),
                method(MemberRef.SOUND_MANAGER_PLAY, SOUND, SOUND_MANAGER, "play(" + SOUND_INSTANCE + ")"),
                method(MemberRef.SIMPLE_SOUND_FOR_UI, SOUND, SIMPLE_SOUND_INSTANCE,
                        "forUI(" + HOLDER + ",float)"),
                field(MemberRef.SOUND_UI_BUTTON_CLICK, SOUND, SOUND_EVENTS, "UI_BUTTON_CLICK"));
    }

    /** Auto Direct-Connecting to a friend's world over the relay loopback. */
    protected List<MemberBinding> directConnectBindings() {
        return List.of(
                field(MemberRef.MINECRAFT_SCREEN, DIRECT_CONNECT, MINECRAFT, "screen"),
                method(MemberRef.CONNECT_START, DIRECT_CONNECT, CONNECT_SCREEN,
                        "startConnecting(" + SCREEN + "," + MINECRAFT + "," + SERVER_ADDRESS + ","
                                + SERVER_DATA + ",boolean," + TRANSFER_STATE + ")"),
                method(MemberRef.ADDRESS_PARSE, DIRECT_CONNECT, SERVER_ADDRESS,
                        "parseString(java.lang.String)"),
                constructor(MemberRef.SERVER_DATA_CTOR, DIRECT_CONNECT, SERVER_DATA,
                        "<init>(java.lang.String,java.lang.String," + SERVER_DATA_TYPE + ")"),
                field(MemberRef.SERVER_TYPE_OTHER, DIRECT_CONNECT, SERVER_DATA_TYPE, "OTHER"),
                // Save + leave the current world to the title before connecting: halt the
                // integrated (incl. LAN) server so it stops+saves — the trigger the bare
                // disconnect lacks for a LAN-published world — then the terminal disconnect
                // closes the connection, waits for shutdown, and installs the title screen.
                method(MemberRef.MINECRAFT_SERVER_HALT, DIRECT_CONNECT, MINECRAFT_SERVER, "halt(boolean)"),
                method(MemberRef.MINECRAFT_DISCONNECT_SCREEN, DIRECT_CONNECT, MINECRAFT,
                        "disconnect(" + SCREEN + ",boolean)"),
                constructor(MemberRef.TITLE_SCREEN_CTOR, DIRECT_CONNECT, TITLE_SCREEN, "<init>()"));
    }

    @Override
    public final List<HookSpec> hooks() {
        List<HookSpec> all = new ArrayList<>();
        all.addAll(renderHooks());
        all.addAll(tickHooks());
        all.addAll(inputHooks());
        return List.copyOf(all);
    }

    /**
     * Draw the overlay on top of the rendered screen. TitleScreen overrides
     * {@code render()} (panorama/logo) so both classes are hooked; the override's
     * obfuscated name comes from the base Screen table.
     */
    protected List<HookSpec> renderHooks() {
        String render = renderMethodName() + "(" + guiGraphicsClass() + ",int,int,float)";
        // Look the method NAME up on the root Renderable interface (see RENDERABLE) so it resolves under
        // intermediary as well as obf/identity; instrument both Screen and its TitleScreen override.
        return List.of(
                HookSpec.inherited(SCREEN, RENDERABLE, render, HookKind.RENDER_OVERLAY),
                HookSpec.inherited(TITLE_SCREEN, RENDERABLE, render, HookKind.RENDER_OVERLAY));
    }

    /** Observe the client tick (drives auto open-to-LAN and auto Direct-Connect). */
    protected List<HookSpec> tickHooks() {
        return List.of(HookSpec.own(MINECRAFT, "tick()", HookKind.CLIENT_TICK));
    }

    /**
     * Consume clicks/keys/chars in the overlay. The pre-1.21.9 model passes the
     * values as primitives; the methods live at different points in the Screen
     * hierarchy (keyPressed on Screen; mouse/scroll/char on the container-event
     * handler chain), so candidates are offered for each class and {@code Hooks}
     * instruments whichever one actually declares the method on this version. A
     * newer profile overrides this for the single-event-record model.
     */
    protected List<HookSpec> inputHooks() {
        String mouseClicked = "mouseClicked(double,double,int)";
        String mouseScrolled = "mouseScrolled(double,double,double,double)";
        String keyPressed = "keyPressed(int,int,int)";
        String charTyped = "charTyped(char,int)";
        // Resolve every input method NAME on the root GuiEventListener interface (see GUI_EVENT_LISTENER);
        // instrument each class in the hierarchy that may override it — the transformer skips the ones
        // whose bytecode doesn't declare the method on this version.
        return List.of(
                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, keyPressed, HookKind.KEY_PRESS),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, keyPressed, HookKind.KEY_PRESS),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, mouseClicked, HookKind.MOUSE_CLICK),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseClicked,
                        HookKind.MOUSE_CLICK),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseClicked,
                        HookKind.MOUSE_CLICK),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, mouseScrolled, HookKind.MOUSE_SCROLL),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseScrolled,
                        HookKind.MOUSE_SCROLL),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseScrolled,
                        HookKind.MOUSE_SCROLL),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, charTyped, HookKind.CHAR_TYPED),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, charTyped,
                        HookKind.CHAR_TYPED),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, charTyped,
                        HookKind.CHAR_TYPED));
    }
}
