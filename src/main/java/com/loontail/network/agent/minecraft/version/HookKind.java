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
     * Before every {@code RETURN} of {@code Screen.render(GuiGraphics,int,int,float)}:
     * {@code LoontailHooks.onRenderOverlay(this, gfx)} — draws the overlay on top of
     * everything the screen already drew. Loads {@code this} and the graphics context.
     */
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
