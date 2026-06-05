package com.loontail.network.agent.minecraft.version;

/**
 * Stable, version-independent keys for every Minecraft member the in-game UI
 * touches. Code in {@code MinecraftBridge} refers to Minecraft only through these
 * keys; a {@link VersionProfile} maps each key to the concrete class / method /
 * field / constructor for one Minecraft version. Adding support for a new version
 * therefore means writing a new profile that binds these same keys — the bridge
 * itself never changes.
 *
 * <p>The names read top-down as {@code OWNER_MEMBER}.
 */
public enum MemberRef {

    // --- Classes referenced directly (instanceof checks) ---------------------
    TITLE_SCREEN_CLASS,
    PAUSE_SCREEN_CLASS,

    // --- Minecraft client ----------------------------------------------------
    MINECRAFT_GET_INSTANCE,
    MINECRAFT_EXECUTE,
    MINECRAFT_TOAST_MANAGER,
    MINECRAFT_SKIN_MANAGER,
    MINECRAFT_GAME_PROFILE,
    MINECRAFT_SINGLEPLAYER_SERVER,
    MINECRAFT_CONNECTION,
    MINECRAFT_FONT,
    MINECRAFT_LEVEL,
    MINECRAFT_PLAYER,
    MINECRAFT_SCREEN,

    // --- Screen geometry -----------------------------------------------------
    SCREEN_WIDTH,
    SCREEN_HEIGHT,

    // --- Drawing -------------------------------------------------------------
    GUI_FILL,
    GUI_DRAW_STRING,
    GUI_ENABLE_SCISSOR,
    GUI_DISABLE_SCISSOR,
    GUI_POSE,
    POSE_PUSH,
    POSE_POP,
    POSE_TRANSLATE,
    FONT_WIDTH,

    // --- Input events (1.21.9+ unified event-object model) -------------------
    // Accessors the bridge reads out of KeyEvent / MouseButtonEvent / CharacterEvent
    // so the overlay's input handlers still work after the 1.21.9 input rewrite.
    KEY_EVENT_KEY,
    MOUSE_EVENT_X,
    MOUSE_EVENT_Y,
    MOUSE_EVENT_BUTTON,
    CHAR_EVENT_CODEPOINT,

    // --- Text components -----------------------------------------------------
    COMPONENT_LITERAL,

    // --- Toasts --------------------------------------------------------------
    TOAST_ADD,
    TOAST_ID_PERIODIC,

    // --- Avatars (skin faces) ------------------------------------------------
    SKIN_GET_INSECURE,
    /** 1.21.9+ async replacement: {@code SkinManager.createLookup(GameProfile,boolean)} → {@code Supplier<PlayerSkin>}. */
    SKIN_CREATE_LOOKUP,
    FACE_DRAW,
    GAME_PROFILE_CTOR,

    // --- Integrated server / open-to-LAN -------------------------------------
    SERVER_IS_PUBLISHED,
    SERVER_GET_PORT,
    SERVER_PUBLISH,
    SERVER_DEFAULT_GAME_TYPE,
    SERVER_SET_ONLINE_MODE,
    SERVER_PLAYER_LIST,
    PLAYER_LIST_GET_PLAYERS,
    PLAYER_LIST_GET_PLAYER,
    PLAYER_LIST_OP,
    PLAYER_LIST_DEOP,
    PLAYER_LIST_IS_OP,
    PLAYER_LIST_IS_ALLOW_COMMANDS,
    PLAYER_LIST_SET_ALLOW_COMMANDS,
    PLAYER_GAME_PROFILE,
    /** 1.21.9+ operator principal: {@code Player.nameAndId()} → {@code NameAndId} (op/deop/isOp take it instead of {@code GameProfile}). */
    PLAYER_NAME_AND_ID,
    /** {@code NameAndId.name()} → the roster display name (Minecraft-side; authlib {@code GameProfile} became a record in 26.x). */
    NAME_AND_ID_NAME,
    /** {@code NameAndId.id()} → the roster uuid. */
    NAME_AND_ID_ID,
    SERVER_PLAYER_CONNECTION,
    CONNECTION_DISCONNECT,
    HTTP_AVAILABLE_PORT,

    // --- Texture icons (rasterised PNG icons drawn via blit) -----------------
    MINECRAFT_TEXTURE_MANAGER,
    NATIVE_IMAGE_READ,
    /** DynamicTexture class; the bridge picks the {@code (NativeImage)} (1.21.4) or {@code (Supplier,NativeImage)} (1.21.5+) ctor reflectively. */
    DYNAMIC_TEXTURE_CLASS,
    TEXTURE_SET_FILTER,
    TEXTURE_MANAGER_REGISTER,
    RESOURCE_LOCATION_OF,
    /** Pre-1.21.6 textured-GUI {@code RenderType} factory; the first blit arg is a {@code Function} built from it. */
    RENDER_TYPE_GUI_TEXTURED,
    /** 1.21.6+ textured-GUI pipeline: {@code RenderPipelines.GUI_TEXTURED} field, passed as the first blit arg. */
    RENDER_PIPELINES_GUI_TEXTURED,
    GUI_BLIT,

    // --- UI sound ------------------------------------------------------------
    MINECRAFT_SOUND_MANAGER,
    SOUND_MANAGER_PLAY,
    SIMPLE_SOUND_FOR_UI,
    SOUND_UI_BUTTON_CLICK,

    // --- Auto Direct-Connect -------------------------------------------------
    CONNECT_START,
    ADDRESS_PARSE,
    SERVER_DATA_CTOR,
    SERVER_TYPE_OTHER,
    /** {@code MinecraftServer.halt(boolean)} — stop+save the integrated (incl. LAN) server before leaving. */
    MINECRAFT_SERVER_HALT,
    /** {@code Minecraft.disconnect(Screen,boolean)} — vanilla's terminal save+leave-to-title. */
    MINECRAFT_DISCONNECT_SCREEN,
    /** {@code TitleScreen()} — the screen the save+leave installs (and the connect's parent). */
    TITLE_SCREEN_CTOR
}
