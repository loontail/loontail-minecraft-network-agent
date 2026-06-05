package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkOverlay;

/**
 * Static call targets that the {@link ScreenTransformer}-injected bytecode calls
 * from inside Minecraft's classes. These run on the Minecraft render/client thread.
 *
 * <p>Kept tiny and dependency-light on purpose: the injected {@code INVOKESTATIC}
 * references these methods by name + descriptor, so their signatures are a byte-stable
 * ABI and must not change. Each static is a thin shim delegating to a swappable instance
 * {@link HookDispatcher} (ADR-0016) that holds the overlay + render-nesting state (and owns
 * bridge-init at the first render-enter, ADR-0017); the dispatcher is published once at install
 * via {@link #install} through a single {@code volatile}. With no dispatcher installed the void
 * hooks no-op and the input hooks default to {@code false} (not consumed), so vanilla keeps
 * handling the event.
 */
public final class LoontailHooks {

    private static volatile HookDispatcher dispatcher;

    private LoontailHooks() {
    }

    /**
     * Install the overlay and the {@link McClient} the dispatcher binds at the first render-enter.
     * Production passes both; the no-overlay path (and tests verifying the fall-through guard) call
     * {@link #setOverlay} with {@code null}.
     */
    public static void install(NetworkOverlay overlay, McClient bridge) {
        dispatcher = new HookDispatcher(overlay, bridge);
    }

    public static void setOverlay(NetworkOverlay value) {
        install(value, null);
    }

    /** {@code Minecraft.tick()} — drives auto open-to-LAN + advertising. */
    public static void onClientTick() {
        HookDispatcher target = dispatcher;
        if (target != null) {
            target.onClientTick();
        }
    }

    /** Entry of {@code Screen.render(...)} — capture the outermost screen, graphics + cursor. */
    public static void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        HookDispatcher target = dispatcher;
        if (target != null) {
            target.onRenderEnter(screen, guiGraphics, mouseX, mouseY);
        }
    }

    /** Tail of {@code Screen.render(...)} — at the outermost exit, draw the overlay on top. */
    public static void onRenderExit() {
        HookDispatcher target = dispatcher;
        if (target != null) {
            target.onRenderExit();
        }
    }

    /** Entry of {@code mouseClicked(...)} — returns true to consume the click. */
    public static boolean onMouseClick(Object screen, double mouseX, double mouseY, int button) {
        HookDispatcher target = dispatcher;
        return target != null && target.onMouseClick(screen, mouseX, mouseY, button);
    }

    /** Entry of {@code mouseScrolled(...)} — returns true to consume the scroll. */
    public static boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX,
                                        double scrollY) {
        HookDispatcher target = dispatcher;
        return target != null && target.onMouseScroll(screen, mouseX, mouseY, scrollX, scrollY);
    }

    /** Entry of {@code keyPressed(...)} — returns true to consume the key. */
    public static boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
        HookDispatcher target = dispatcher;
        return target != null && target.onKeyPress(screen, keyCode, scanCode, modifiers);
    }

    /** Entry of {@code charTyped(...)} — returns true to consume the character. */
    public static boolean onCharTyped(Object screen, char codePoint, int modifiers) {
        HookDispatcher target = dispatcher;
        return target != null && target.onCharTyped(screen, codePoint, modifiers);
    }

    // The 1.21.9+ input model passes a single event record (KeyEvent / MouseButtonEvent /
    // CharacterEvent) instead of primitives; the overlay reads the values back off it.

    /** Entry of {@code keyPressed(KeyEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onKeyPressEvent(Object screen, Object keyEvent) {
        HookDispatcher target = dispatcher;
        return target != null && target.onKeyPressEvent(screen, keyEvent);
    }

    /** Entry of {@code mouseClicked(MouseButtonEvent, boolean)} (1.21.9+) — returns true to consume. */
    public static boolean onMouseClickEvent(Object screen, Object mouseEvent) {
        HookDispatcher target = dispatcher;
        return target != null && target.onMouseClickEvent(screen, mouseEvent);
    }

    /** Entry of {@code charTyped(CharacterEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onCharTypedEvent(Object screen, Object charEvent) {
        HookDispatcher target = dispatcher;
        return target != null && target.onCharTypedEvent(screen, charEvent);
    }
}
