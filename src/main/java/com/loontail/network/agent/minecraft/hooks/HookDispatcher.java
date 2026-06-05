package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.AgentClient;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;

/**
 * The swappable instance behind the static {@link LoontailHooks} ABI. Holds the overlay
 * and the render-nesting state; every {@code LoontailHooks} static delegates here so the
 * dispatch and the render-depth bookkeeping become unit-testable and resettable (a fresh
 * dispatcher per test) without touching the byte-stable {@code INVOKESTATIC} surface the
 * transformer binds to (ADR-0016).
 *
 * <p>The nesting state ({@code renderDepth}/{@code renderScreen}/…) is render-thread-confined:
 * {@code onRenderEnter}/{@code onRenderExit} only ever run on Minecraft's render thread, so it
 * carries no synchronization and is intentionally not {@code volatile}. The dispatcher
 * reference itself is published once at install via {@link LoontailHooks#setOverlay} (a single
 * {@code volatile}), so the render thread sees a fully-constructed instance.
 */
final class HookDispatcher {

    private final NetworkOverlay overlay;

    // Render nesting state (render thread only): a screen may render another via
    // super.render(); we capture (this, gfx) at the OUTERMOST entry and draw at the
    // outermost exit, so the overlay lands on top of everything exactly once.
    // why: no leaked-depth clamp here — the transformer pairs onRenderEnter/onRenderExit
    // via a catch-all, so every increment has a matching decrement on both the return and
    // the throw path and the depth can never leak.
    private int renderDepth;
    private Object renderScreen;
    private Object renderGraphics;
    private int renderMouseX;
    private int renderMouseY;

    HookDispatcher(NetworkOverlay overlay) {
        this.overlay = overlay;
    }

    void onClientTick() {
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

    void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        if (renderDepth == 0) {
            renderScreen = screen;
            renderGraphics = guiGraphics;
            renderMouseX = mouseX;
            renderMouseY = mouseY;
        }
        renderDepth++;
    }

    void onRenderExit() {
        renderDepth--;
        if (renderDepth > 0) {
            return;
        }
        renderDepth = 0;
        Object screen = renderScreen;
        Object guiGraphics = renderGraphics;
        renderScreen = null;
        renderGraphics = null;
        if (overlay == null || screen == null || guiGraphics == null) {
            return;
        }
        try {
            overlay.onRender(screen, guiGraphics, renderMouseX, renderMouseY);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onRenderExit hook error: " + failure);
        }
    }

    boolean onMouseClick(Object screen, double mouseX, double mouseY, int button) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onMouseClick(screen, mouseX, mouseY, button);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseClick hook error: " + failure);
            return false;
        }
    }

    boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX, double scrollY) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onMouseScroll(screen, mouseX, mouseY, scrollX, scrollY);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseScroll hook error: " + failure);
            return false;
        }
    }

    boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onKeyPress(screen, keyCode, scanCode, modifiers);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onKeyPress hook error: " + failure);
            return false;
        }
    }

    boolean onCharTyped(Object screen, char codePoint, int modifiers) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onCharTyped(screen, codePoint, modifiers);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onCharTyped hook error: " + failure);
            return false;
        }
    }

    boolean onKeyPressEvent(Object screen, Object keyEvent) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onKeyPressEvent(screen, keyEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onKeyPressEvent hook error: " + failure);
            return false;
        }
    }

    boolean onMouseClickEvent(Object screen, Object mouseEvent) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onMouseClickEvent(screen, mouseEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onMouseClickEvent hook error: " + failure);
            return false;
        }
    }

    boolean onCharTypedEvent(Object screen, Object charEvent) {
        if (overlay == null) {
            return false;
        }
        try {
            return overlay.onCharTypedEvent(screen, charEvent);
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onCharTypedEvent hook error: " + failure);
            return false;
        }
    }
}
