package com.loontail.network.agent.minecraft.hooks;

import com.loontail.bridge.HookSink;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;

/**
 * The swappable instance behind the static {@link LoontailHooks} ABI. Holds the overlay
 * and the render-nesting state; every {@code LoontailHooks} static delegates here so the
 * dispatch and the render-depth bookkeeping become unit-testable and resettable (a fresh
 * dispatcher per test) without touching the byte-stable {@code INVOKESTATIC} surface the
 * transformer binds to (ADR-0016).
 *
 * <p>It also owns bridge-init: the {@link McClient} binds once at the FIRST
 * {@link #onRenderEnter} — the earliest hook callback that carries a Minecraft object (the
 * {@code screen}), so its class loader is Minecraft's own. {@code onClientTick} is {@code ()V}
 * and carries no loader, so it cannot be the trigger. Init occurs at that first MC-carrying
 * callback; the overlay then consumes the already-or-pending-ready bridge via {@code isReady()}
 * and never re-checks {@code tryInit} per frame (ADR-0017).
 *
 * <p>The nesting state ({@code renderDepth}/{@code renderScreen}/…) and the one-shot
 * {@code bridgeInitDriven} flag are render-thread-confined: {@code onRenderEnter}/
 * {@code onRenderExit} only ever run on Minecraft's render thread, so they carry no
 * synchronization and are intentionally not {@code volatile}. The dispatcher reference itself is
 * published once via {@link LoontailHooks#setSink} (a single {@code volatile}), so the render thread
 * sees a fully-constructed instance.
 *
 * <p>This is the app-side {@link HookSink} implementation: it references the overlay, the
 * {@link McClient} bridge and {@code core} controllers, so unlike the {@code java.base}-only
 * {@link LoontailHooks}/{@link HookSink} bridge it never goes on the bootstrap classloader.
 */
public final class HookDispatcher implements HookSink {

    private final NetworkOverlay overlay;
    private final McClient bridge;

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

    // why: bind-once owned here, not in the render frame — the bridge binds at the first
    // render-enter using the screen's (Minecraft's own) loader, then this flag stops any further
    // tryInit drive. tryInit is itself idempotent, so this is belt-and-braces, not the sole guard.
    private boolean bridgeInitDriven;

    public HookDispatcher(NetworkOverlay overlay, McClient bridge) {
        this.overlay = overlay;
        this.bridge = bridge;
    }

    @Override
    public void onClientTick() {
        HookBridge bridge = HookBridge.get();
        if (bridge == null) {
            return;
        }
        try {
            bridge.onClientTick();
        } catch (Throwable failure) {
            AgentLog.HOOKS.debug("onClientTick hook error: " + failure);
        }
    }

    @Override
    public void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        driveBridgeInit(screen);
        if (renderDepth == 0) {
            renderScreen = screen;
            renderGraphics = guiGraphics;
            renderMouseX = mouseX;
            renderMouseY = mouseY;
        }
        renderDepth++;
    }

    /**
     * Bind the bridge once, at the first render-enter, using the screen's class loader — which is
     * Minecraft's own (the transformer instrumented {@code Screen.render}, so {@code screen} is a
     * real Minecraft class). This is the earliest hook callback that carries an MC object; it
     * preserves bind-once and never-before-a-Screen-loads, and moves the loader capture off the
     * per-frame render path (ADR-0017).
     */
    private void driveBridgeInit(Object screen) {
        if (bridgeInitDriven || bridge == null || screen == null) {
            return;
        }
        bridgeInitDriven = true;
        bridge.tryInit(screen.getClass().getClassLoader());
    }

    @Override
    public void onRenderExit() {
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

    @Override
    public boolean onMouseClick(Object screen, double mouseX, double mouseY, int button) {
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

    @Override
    public boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX, double scrollY) {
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

    @Override
    public boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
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

    @Override
    public boolean onCharTyped(Object screen, char codePoint, int modifiers) {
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

    @Override
    public boolean onKeyPressEvent(Object screen, Object keyEvent) {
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

    @Override
    public boolean onMouseClickEvent(Object screen, Object mouseEvent) {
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

    @Override
    public boolean onCharTypedEvent(Object screen, Object charEvent) {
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
