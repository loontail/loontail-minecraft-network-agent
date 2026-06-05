package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;

import java.util.List;
import java.util.UUID;

/**
 * The typed reflective facade the UI and orchestrator drive Minecraft through: fill a
 * rectangle, draw text, show a toast, read the integrated server, open to LAN, direct-connect.
 * Callers depend on this port, never the concrete {@link MinecraftBridge} (its sole production
 * implementation), so the rendering/host/join paths can be exercised against an in-memory fake
 * instead of obfuscated classes loaded by Minecraft's own class loader (ADR-0017).
 *
 * <p>Method contracts (threading, best-effort degradation, exceptions) are documented on
 * {@link MinecraftBridge}; this interface only restates the surface.
 */
public interface McClient {

    /** Resolve all bindings once, using Minecraft's own class loader. */
    boolean tryInit(ClassLoader minecraftLoader);

    boolean isReady();

    /** Whether the running version provides {@code capability}. */
    boolean supports(Capability capability);

    // --- Client + fonts ----------------------------------------------------

    Object minecraft() throws Exception;

    Object currentFont() throws Exception;

    void execute(Object minecraft, Runnable task) throws Exception;

    // --- Screen geometry + type checks -------------------------------------

    int screenWidth(Object screen) throws Exception;

    int screenHeight(Object screen) throws Exception;

    boolean isTitleScreen(Object screen);

    boolean isPauseScreen(Object screen);

    // --- Input events (1.21.9+ unified event-object model) -----------------

    boolean supportsInputEvents();

    int keyEventCode(Object keyEvent) throws Exception;

    double mouseEventX(Object mouseEvent) throws Exception;

    double mouseEventY(Object mouseEvent) throws Exception;

    int mouseEventButton(Object mouseEvent) throws Exception;

    int charEventCodepoint(Object charEvent) throws Exception;

    // --- Drawing -----------------------------------------------------------

    void fill(Object guiGraphics, int left, int top, int right, int bottom, int color)
            throws Exception;

    void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                    boolean shadow) throws Exception;

    int fontWidth(Object font, String text) throws Exception;

    void enableScissor(Object guiGraphics, int left, int top, int right, int bottom)
            throws Exception;

    void disableScissor(Object guiGraphics) throws Exception;

    void pushZ(Object guiGraphics, double z) throws Exception;

    void popZ(Object guiGraphics) throws Exception;

    // --- Texture icons (rasterised PNG icons) ------------------------------

    boolean supportsTextureIcons();

    Object registerIconTexture(String id, byte[] png);

    void blitIcon(Object guiGraphics, Object location, int x, int y, int size, int textureSize,
                  int color);

    // --- Toasts ------------------------------------------------------------

    void toast(Object minecraft, String title, String body) throws Exception;

    // --- UI sound ----------------------------------------------------------

    void playClick();

    // --- Avatars (skin faces) ----------------------------------------------

    void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size);

    void drawSelfFace(Object guiGraphics, int x, int y, int size);

    // --- Integrated server / auto open-to-LAN ------------------------------

    Object singleplayerServer(Object minecraft) throws Exception;

    boolean serverIsPublished(Object server) throws Exception;

    int serverPort(Object server) throws Exception;

    boolean inWorldReady(Object minecraft) throws Exception;

    boolean inWorld(Object minecraft) throws Exception;

    boolean publishToLan(Object server, boolean allowCommands) throws Exception;

    void setServerOnlineMode(Object server, boolean online) throws Exception;

    List<String[]> worldPlayers(Object server);

    boolean cheatsAllowed(Object server);

    void setCheatsAllowed(Object server, boolean allow);

    void setPlayerOp(Object server, String uuid, boolean op);

    void kickPlayer(Object server, String uuid, String reason);

    // --- Auto Direct-Connect (joining a friend's world) --------------------

    void connectToServer(String address);

    void requestLeaveWithSave();
}
