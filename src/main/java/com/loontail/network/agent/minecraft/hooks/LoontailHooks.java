package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.AgentClient;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;

/**
 * Static call targets that the {@link ScreenTransformer}-injected bytecode calls
 * from inside Minecraft's classes. These run on the Minecraft render/client thread.
 * Everything is wrapped so a failure can never propagate into the game; the input
 * hooks default to {@code false} (not consumed) on error, so vanilla keeps handling
 * the event.
 *
 * <p>Kept tiny and dependency-light on purpose: the injected {@code INVOKESTATIC}
 * references these methods by name + descriptor, so their signatures must stay
 * stable.
 */
public final class LoontailHooks {

    private static volatile NetworkOverlay overlay;

    // Render nesting state (render thread only): a screen may render another via
    // super.render(); we capture (this, gfx) at the OUTERMOST entry and draw at the
    // outermost exit, so the overlay lands on top of everything exactly once.
    private static int renderDepth;
    private static Object renderScreen;
    private static Object renderGraphics;
    private static int renderMouseX;
    private static int renderMouseY;

    private LoontailHooks() {
    }

    public static void setOverlay(NetworkOverlay value) {
        overlay = value;
    }

    /** {@code Minecraft.tick()} — drives auto open-to-LAN + advertising. */
    public static void onClientTick() {
        AgentClient client = AgentClient.get();
        if (client == null) {
            return;
        }
        try {
            client.onClientTick();
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onClientTick hook error: " + failure);
        }
    }

    /** Entry of {@code Screen.render(...)} — capture the outermost screen, graphics + cursor. */
    public static void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        if (renderDepth < 0 || renderDepth > 64) {
            renderDepth = 0; // recover from a leaked nesting (e.g. a mid-render throw)
        }
        if (renderDepth == 0) {
            renderScreen = screen;
            renderGraphics = guiGraphics;
            renderMouseX = mouseX;
            renderMouseY = mouseY;
        }
        renderDepth++;
    }

    /** Tail of {@code Screen.render(...)} — at the outermost exit, draw the overlay on top. */
    public static void onRenderExit() {
        renderDepth--;
        if (renderDepth > 0) {
            return;
        }
        renderDepth = 0;
        Object screen = renderScreen;
        Object guiGraphics = renderGraphics;
        renderScreen = null;
        renderGraphics = null;
        NetworkOverlay target = overlay;
        if (target == null || screen == null || guiGraphics == null) {
            return;
        }
        try {
            target.onRender(screen, guiGraphics, renderMouseX, renderMouseY);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onRenderOverlay hook error: " + failure);
        }
    }

    /** Entry of {@code mouseClicked(...)} — returns true to consume the click. */
    public static boolean onMouseClick(Object screen, double mouseX, double mouseY, int button) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onMouseClick(screen, mouseX, mouseY, button);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseClick hook error: " + failure);
            return false;
        }
    }

    /** Entry of {@code mouseScrolled(...)} — returns true to consume the scroll. */
    public static boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX,
                                        double scrollY) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onMouseScroll(screen, mouseX, mouseY, scrollX, scrollY);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseScroll hook error: " + failure);
            return false;
        }
    }

    /** Entry of {@code keyPressed(...)} — returns true to consume the key. */
    public static boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onKeyPress(screen, keyCode, scanCode, modifiers);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onKeyPress hook error: " + failure);
            return false;
        }
    }

    /** Entry of {@code charTyped(...)} — returns true to consume the character. */
    public static boolean onCharTyped(Object screen, char codePoint, int modifiers) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onCharTyped(screen, codePoint, modifiers);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onCharTyped hook error: " + failure);
            return false;
        }
    }

    // The 1.21.9+ input model passes a single event record (KeyEvent / MouseButtonEvent /
    // CharacterEvent) instead of primitives; the overlay reads the values back off it.

    /** Entry of {@code keyPressed(KeyEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onKeyPressEvent(Object screen, Object keyEvent) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onKeyPressEvent(screen, keyEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onKeyPressEvent hook error: " + failure);
            return false;
        }
    }

    /** Entry of {@code mouseClicked(MouseButtonEvent, boolean)} (1.21.9+) — returns true to consume. */
    public static boolean onMouseClickEvent(Object screen, Object mouseEvent) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onMouseClickEvent(screen, mouseEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseClickEvent hook error: " + failure);
            return false;
        }
    }

    /** Entry of {@code charTyped(CharacterEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onCharTypedEvent(Object screen, Object charEvent) {
        NetworkOverlay target = overlay;
        if (target == null) {
            return false;
        }
        try {
            return target.onCharTypedEvent(screen, charEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onCharTypedEvent hook error: " + failure);
            return false;
        }
    }
}
