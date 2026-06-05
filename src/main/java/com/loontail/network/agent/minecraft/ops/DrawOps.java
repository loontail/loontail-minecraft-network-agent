package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.MemberRef;

/**
 * CORE capability adapter: the mandatory panel-drawing primitives, the client/font
 * handles and toasts. Every member it touches belongs to {@link com.loontail.network.agent.minecraft.version.FeatureGroup#CORE},
 * which must resolve for the bridge to be {@code ready} at all — so these calls are
 * unconditional (no {@code supports(...)} gate), except the {@code pose()} z-layer raise
 * which is era-branched on {@link MemberRef#POSE_PUSH}/{@link MemberRef#POSE_POP} ({@code has(...)})
 * because the 3D pose stack is absent from 1.21.6 onward.
 *
 * <p>Holds the same immutable {@link MinecraftBindings} as every sibling adapter; the
 * shared CORE client/literal/execute primitives it exposes are reused by the optional
 * adapters (avatars, sound, icons, host, join) for their own client-instance access.
 */
public final class DrawOps {

    private final MinecraftBindings bindings;

    public DrawOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    public Object minecraft() throws Exception {
        return bindings.method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
    }

    /** The active font of the running client (the common {@code font(minecraft())}). */
    public Object currentFont() throws Exception {
        return bindings.field(MemberRef.MINECRAFT_FONT).get(minecraft());
    }

    public void execute(Object minecraft, Runnable task) throws Exception {
        bindings.method(MemberRef.MINECRAFT_EXECUTE).invoke(minecraft, task);
    }

    public int screenWidth(Object screen) throws Exception {
        return (int) bindings.field(MemberRef.SCREEN_WIDTH).get(screen);
    }

    public int screenHeight(Object screen) throws Exception {
        return (int) bindings.field(MemberRef.SCREEN_HEIGHT).get(screen);
    }

    public boolean isTitleScreen(Object screen) {
        return bindings.type(MemberRef.TITLE_SCREEN_CLASS).isInstance(screen);
    }

    public boolean isPauseScreen(Object screen) {
        return bindings.type(MemberRef.PAUSE_SCREEN_CLASS).isInstance(screen);
    }

    public void fill(Object guiGraphics, int left, int top, int right, int bottom, int color)
            throws Exception {
        bindings.method(MemberRef.GUI_FILL).invoke(guiGraphics, left, top, right, bottom, color);
    }

    public void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                           boolean shadow) throws Exception {
        bindings.method(MemberRef.GUI_DRAW_STRING).invoke(guiGraphics, font, text, x, y, color, shadow);
    }

    public int fontWidth(Object font, String text) throws Exception {
        return (int) bindings.method(MemberRef.FONT_WIDTH).invoke(font, text);
    }

    /** Build a literal {@code Component} from {@code text} (CORE; reused by toasts and the join flow). */
    public Object literal(String text) throws Exception {
        return bindings.method(MemberRef.COMPONENT_LITERAL).invoke(null, text == null ? "" : text);
    }

    /** Clip subsequent drawing to the given GUI-space rectangle (for scrollable lists). */
    public void enableScissor(Object guiGraphics, int left, int top, int right, int bottom)
            throws Exception {
        bindings.method(MemberRef.GUI_ENABLE_SCISSOR).invoke(guiGraphics, left, top, right, bottom);
    }

    public void disableScissor(Object guiGraphics) throws Exception {
        bindings.method(MemberRef.GUI_DISABLE_SCISSOR).invoke(guiGraphics);
    }

    /** Push a translated pose so subsequent drawing renders {@code z} in front. */
    public void pushZ(Object guiGraphics, double z) throws Exception {
        // The 3D PoseStack Z-layer exists only before 1.21.6. From 1.21.6 GuiGraphics.pose()
        // returns a 2D Matrix3x2fStack with no Z axis; the overlay draws at the render tail so
        // it is already on top, and the pose bindings are absent — the layer raise is a no-op.
        if (!bindings.has(MemberRef.POSE_PUSH)) {
            return;
        }
        Object pose = bindings.method(MemberRef.GUI_POSE).invoke(guiGraphics);
        bindings.method(MemberRef.POSE_PUSH).invoke(pose);
        bindings.method(MemberRef.POSE_TRANSLATE).invoke(pose, 0.0, 0.0, z);
    }

    public void popZ(Object guiGraphics) throws Exception {
        if (!bindings.has(MemberRef.POSE_POP)) {
            return;
        }
        Object pose = bindings.method(MemberRef.GUI_POSE).invoke(guiGraphics);
        bindings.method(MemberRef.POSE_POP).invoke(pose);
    }

    /** Show a Minecraft toast (the vanilla periodic-notification toast). */
    public void toast(Object minecraft, String title, String body) throws Exception {
        Object toastManager = bindings.method(MemberRef.MINECRAFT_TOAST_MANAGER).invoke(minecraft);
        Object toastId = bindings.field(MemberRef.TOAST_ID_PERIODIC).get(null);
        bindings.method(MemberRef.TOAST_ADD)
                .invoke(null, toastManager, toastId, literal(title), literal(body));
    }
}
