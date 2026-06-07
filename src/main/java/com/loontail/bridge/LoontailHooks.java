package com.loontail.bridge;

/**
 * Static call targets that the {@code ScreenTransformer}-injected bytecode calls from inside
 * Minecraft's classes. These run on the Minecraft render/client thread.
 *
 * <p>Kept tiny and dependency-light on purpose: the injected {@code INVOKESTATIC} references these
 * methods by name + descriptor, so their signatures are a byte-stable ABI and must not change. Each
 * static is a thin shim delegating to a swappable {@link HookSink} (ADR-0016) that holds the overlay +
 * render-nesting state (and owns bridge-init at the first render-enter, ADR-0017); the sink is published
 * once via {@link #setSink} through a single {@code volatile}. With no sink installed the void hooks
 * no-op and the input hooks default to {@code false} (not consumed), so vanilla keeps handling the event.
 *
 * <p>This class and {@link HookSink} are the ONLY types in {@code com.loontail.bridge} and depend only on
 * {@code java.base}, so under an isolating mod loader they can be shipped as a nested bootstrap-only jar
 * (excluded from the main jar) where the instrumented game classes can resolve them — without dragging
 * the network/UI graph, which uses {@code java.net.http}, onto a classloader that cannot host it.
 */
public final class LoontailHooks {

    private static volatile HookSink sink;

    private LoontailHooks() {
    }

    /**
     * Publish the sink the hooks delegate to (the app-side {@code HookDispatcher} in production).
     * Passing {@code null} clears it, so the void hooks no-op and the input guards fall through —
     * the path the no-overlay mode and the fall-through tests exercise.
     */
    public static void setSink(HookSink value) {
        sink = value;
    }

    /** {@code Minecraft.tick()} — drives auto open-to-LAN + advertising. */
    public static void onClientTick() {
        HookSink target = sink;
        if (target != null) {
            target.onClientTick();
        }
    }

    /** Entry of {@code Screen.render(...)} — capture the outermost screen, graphics + cursor. */
    public static void onRenderEnter(Object screen, Object guiGraphics, int mouseX, int mouseY) {
        HookSink target = sink;
        if (target != null) {
            target.onRenderEnter(screen, guiGraphics, mouseX, mouseY);
        }
    }

    /** Tail of {@code Screen.render(...)} — at the outermost exit, draw the overlay on top. */
    public static void onRenderExit() {
        HookSink target = sink;
        if (target != null) {
            target.onRenderExit();
        }
    }

    /** Entry of {@code mouseClicked(...)} — returns true to consume the click. */
    public static boolean onMouseClick(Object screen, double mouseX, double mouseY, int button) {
        HookSink target = sink;
        return target != null && target.onMouseClick(screen, mouseX, mouseY, button);
    }

    /** Entry of {@code mouseScrolled(...)} — returns true to consume the scroll. */
    public static boolean onMouseScroll(Object screen, double mouseX, double mouseY, double scrollX,
                                        double scrollY) {
        HookSink target = sink;
        return target != null && target.onMouseScroll(screen, mouseX, mouseY, scrollX, scrollY);
    }

    /** Entry of {@code keyPressed(...)} — returns true to consume the key. */
    public static boolean onKeyPress(Object screen, int keyCode, int scanCode, int modifiers) {
        HookSink target = sink;
        return target != null && target.onKeyPress(screen, keyCode, scanCode, modifiers);
    }

    /** Entry of {@code charTyped(...)} — returns true to consume the character. */
    public static boolean onCharTyped(Object screen, char codePoint, int modifiers) {
        HookSink target = sink;
        return target != null && target.onCharTyped(screen, codePoint, modifiers);
    }

    // The 1.21.9+ input model passes a single event record (KeyEvent / MouseButtonEvent /
    // CharacterEvent) instead of primitives; the overlay reads the values back off it.

    /** Entry of {@code keyPressed(KeyEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onKeyPressEvent(Object screen, Object keyEvent) {
        HookSink target = sink;
        return target != null && target.onKeyPressEvent(screen, keyEvent);
    }

    /** Entry of {@code mouseClicked(MouseButtonEvent, boolean)} (1.21.9+) — returns true to consume. */
    public static boolean onMouseClickEvent(Object screen, Object mouseEvent) {
        HookSink target = sink;
        return target != null && target.onMouseClickEvent(screen, mouseEvent);
    }

    /** Entry of {@code charTyped(CharacterEvent)} (1.21.9+) — returns true to consume. */
    public static boolean onCharTypedEvent(Object screen, Object charEvent) {
        HookSink target = sink;
        return target != null && target.onCharTypedEvent(screen, charEvent);
    }
}
