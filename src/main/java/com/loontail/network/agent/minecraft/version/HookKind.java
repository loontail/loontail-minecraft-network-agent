package com.loontail.network.agent.minecraft.version;

/**
 * What the {@code ScreenTransformer} injects at a hooked Minecraft method, and
 * where. Each kind loads only the locals that are provably live at its injection
 * point, so the original stack-map frames stay valid (no {@code COMPUTE_FRAMES},
 * which would load classes mid-transform).
 *
 * <p>The input kinds inject a <em>conditional early return</em> at method entry:
 * they call a boolean hook and, if it returns {@code true}, return {@code true}
 * immediately (consuming the event so vanilla never sees it). This adds one branch
 * whose target is the method's own initial frame, emitted as an explicit
 * {@code F_SAME} frame — valid under {@code COMPUTE_MAXS} with no class loading.
 */
public enum HookKind {

    /** At ENTRY, no arguments: {@code LoontailHooks.onClientTick()}. */
    CLIENT_TICK,

    /**
     * On {@code Screen.render(GuiGraphics,int,int,float)}: capture
     * {@code (this, gfx, mouseX, mouseY)} at ENTRY via {@code LoontailHooks.onRenderEnter}
     * and draw the overlay before every {@code RETURN} via {@code LoontailHooks.onRenderExit},
     * so it lands on top of everything the screen already drew, exactly once across nested
     * {@code super.render(...)} calls. The tail can't reload the locals (render() chops them at
     * return), which is why the graphics context is captured at entry.
     */
    // why: the instrumented method is render() — NOT renderBackground (a pre-refactor name kept
    // only in stale doc prose); do not "add the missing renderBackground hook".
    RENDER_OVERLAY,

    /** At ENTRY of {@code mouseClicked(double,double,int)}: consume if the overlay handled it. */
    MOUSE_CLICK,

    /** At ENTRY of {@code mouseScrolled(double,double,double,double)}: consume if it scrolled. */
    MOUSE_SCROLL,

    /** At ENTRY of {@code keyPressed(int,int,int)}: consume if the overlay handled the key. */
    KEY_PRESS,

    /** At ENTRY of {@code charTyped(char,int)}: consume if a focused field accepted it. */
    CHAR_TYPED
}
