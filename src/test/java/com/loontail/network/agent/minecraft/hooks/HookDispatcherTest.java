package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

/**
 * Unit pins for the {@link HookDispatcher} instance seam behind {@link LoontailHooks}
 * (ADR-0016): a fresh dispatcher per test makes the render-nesting state machine
 * resettable and directly assertable, which the process-global statics never were.
 *
 * <p>The dispatcher is built with a {@code null} overlay so the nesting arithmetic and
 * the input fall-through are exercised without a live Minecraft loader; the actual
 * {@code overlay.onRender} draw at the outermost exit is covered by the in-game
 * manual-confirm and the transformer's defineClass nets. The nesting fields are
 * render-thread-confined internal state, read here reflectively (same package, white-box)
 * to assert the capture/clear/clamp transitions.
 */
class HookDispatcherTest {

    private static int depth(HookDispatcher d) throws Exception {
        return (int) field("renderDepth").getInt(d);
    }

    private static Object screen(HookDispatcher d) throws Exception {
        return field("renderScreen").get(d);
    }

    private static Object graphics(HookDispatcher d) throws Exception {
        return field("renderGraphics").get(d);
    }

    private static int mouseX(HookDispatcher d) throws Exception {
        return field("renderMouseX").getInt(d);
    }

    private static int mouseY(HookDispatcher d) throws Exception {
        return field("renderMouseY").getInt(d);
    }

    private static Field field(String name) throws Exception {
        Field f = HookDispatcher.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    void enterCapturesOutermostScreenGraphicsAndCursor() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        Object outerScreen = new Object();
        Object outerGfx = new Object();

        d.onRenderEnter(outerScreen, outerGfx, 7, 11);

        assertEquals(1, depth(d), "depth incremented at entry");
        assertSame(outerScreen, screen(d), "captured the outermost screen");
        assertSame(outerGfx, graphics(d), "captured the outermost graphics");
        assertEquals(7, mouseX(d), "captured the outermost mouseX");
        assertEquals(11, mouseY(d), "captured the outermost mouseY");
    }

    @Test
    void nestedEnterDoesNotRecaptureUntilOutermostClears() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        Object outerScreen = new Object();
        Object outerGfx = new Object();
        Object innerScreen = new Object();
        Object innerGfx = new Object();

        d.onRenderEnter(outerScreen, outerGfx, 1, 2);
        d.onRenderEnter(innerScreen, innerGfx, 3, 4); // super.render(): inner frame

        assertEquals(2, depth(d), "nested entry stacks the depth");
        assertSame(outerScreen, screen(d), "the inner frame does NOT overwrite the outermost capture");
        assertSame(outerGfx, graphics(d), "graphics stays the outermost");
        assertEquals(1, mouseX(d), "cursor stays the outermost");
        assertEquals(2, mouseY(d), "cursor stays the outermost");
    }

    @Test
    void exitClearsCaptureOnlyAtOutermost() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        Object outerScreen = new Object();
        Object outerGfx = new Object();

        d.onRenderEnter(outerScreen, outerGfx, 5, 6);
        d.onRenderEnter(new Object(), new Object(), 9, 9);

        d.onRenderExit(); // leaves the inner frame; still nested
        assertEquals(1, depth(d), "depth decremented but still nested");
        assertSame(outerScreen, screen(d), "capture retained while still nested");
        assertSame(outerGfx, graphics(d), "capture retained while still nested");

        d.onRenderExit(); // leaves the outermost frame
        assertEquals(0, depth(d), "depth back to zero at the outermost exit");
        assertNull(screen(d), "outermost exit clears the screen capture");
        assertNull(graphics(d), "outermost exit clears the graphics capture");
    }

    @Test
    void balancedEnterExitReturnsToZero() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        d.onRenderEnter(new Object(), new Object(), 0, 0);
        d.onRenderExit();
        assertEquals(0, depth(d), "a balanced enter/exit leaves depth at zero");
        assertNull(screen(d), "and clears the capture");
    }

    @Test
    void enterRecoversFromALeakedNesting() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        field("renderDepth").setInt(d, 65); // simulate a leaked depth (e.g. a prior mid-render throw)
        Object freshScreen = new Object();
        Object freshGfx = new Object();

        d.onRenderEnter(freshScreen, freshGfx, 8, 8);

        assertEquals(1, depth(d), "a leaked (>64) depth is clamped to 0, then this entry becomes outermost");
        assertSame(freshScreen, screen(d), "the recovered top-level frame recaptures");
        assertSame(freshGfx, graphics(d), "the recovered top-level frame recaptures graphics");
    }

    @Test
    void enterRecoversFromANegativeDepth() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        field("renderDepth").setInt(d, -3);
        Object freshScreen = new Object();

        d.onRenderEnter(freshScreen, new Object(), 0, 0);

        assertEquals(1, depth(d), "a negative depth is clamped to 0, then this entry becomes outermost");
        assertSame(freshScreen, screen(d), "the recovered top-level frame recaptures");
    }

    @Test
    void exitWithNoOverlayIsANoOpAndDoesNotThrow() throws Exception {
        HookDispatcher d = new HookDispatcher(null);
        d.onRenderEnter(new Object(), new Object(), 0, 0);
        d.onRenderExit(); // overlay is null → no draw, no throw
        assertEquals(0, depth(d), "exit still completes the bookkeeping with no overlay");
    }

    @Test
    void inputHooksFallThroughToFalseWithNoOverlay() {
        HookDispatcher d = new HookDispatcher(null);
        assertFalse(d.onMouseClick(new Object(), 0.0, 0.0, 0), "mouse click not consumed without an overlay");
        assertFalse(d.onMouseScroll(new Object(), 0.0, 0.0, 0.0, 0.0), "scroll not consumed");
        assertFalse(d.onKeyPress(new Object(), 0, 0, 0), "key not consumed");
        assertFalse(d.onCharTyped(new Object(), 'a', 0), "char not consumed");
        assertFalse(d.onKeyPressEvent(new Object(), new Object()), "key event not consumed");
        assertFalse(d.onMouseClickEvent(new Object(), new Object()), "mouse event not consumed");
        assertFalse(d.onCharTypedEvent(new Object(), new Object()), "char event not consumed");
    }

    @Test
    void clientTickIsANoOpWithoutAnInstalledAgentClient() {
        HookDispatcher d = new HookDispatcher(null);
        d.onClientTick(); // AgentClient.get() is null in the test JVM → returns early, no throw
    }
}
