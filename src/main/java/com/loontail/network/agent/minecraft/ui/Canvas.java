package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.minecraft.McClient;

import java.util.UUID;

/**
 * The production {@link Surface} for one frame: thin wrappers over the {@link McClient}
 * that draw the primitive ops (rectangles, text, a scissor clip, a z-layer push/pop,
 * avatars and tinted icons) and report the screen metrics. The sharp panels, button
 * boxes and clipped/centred text are composed from these primitives by {@code Surface}'s
 * default methods. Methods throw on a binding failure; the overlay wraps each frame so a
 * failure disables the UI, never crashes.
 */
final class Canvas implements Surface {

    private final McClient bridge;
    private final Object guiGraphics;
    private final Object font;
    private final int width;
    private final int height;

    Canvas(McClient bridge, Object guiGraphics, Object font, int width, int height) {
        this.bridge = bridge;
        this.guiGraphics = guiGraphics;
        this.font = font;
        this.width = width;
        this.height = height;
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public void rect(int x, int y, int width, int height, int color) throws Exception {
        if (width <= 0 || height <= 0) {
            return;
        }
        bridge.fill(guiGraphics, x, y, x + width, y + height, color);
    }

    @Override
    public int textWidth(String text) throws Exception {
        return text == null ? 0 : bridge.fontWidth(font, text);
    }

    @Override
    public void text(String text, int x, int y, int color) throws Exception {
        bridge.drawString(guiGraphics, font, text == null ? "" : text, x, y, color, true);
    }

    @Override
    public void pushClip(int x, int y, int width, int height) throws Exception {
        bridge.enableScissor(guiGraphics, x, y, x + width, y + height);
    }

    @Override
    public void popClip() throws Exception {
        bridge.disableScissor(guiGraphics);
    }

    @Override
    public void pushLayer(double z) throws Exception {
        bridge.pushZ(guiGraphics, z);
    }

    @Override
    public void popLayer() throws Exception {
        bridge.popZ(guiGraphics);
    }

    @Override
    public void avatar(UUID uuid, String name, int x, int y, int size) {
        bridge.drawFace(guiGraphics, uuid, name, x, y, size);
    }

    @Override
    public void blitIcon(Object location, int x, int y, int size, int textureSize, int color) throws Exception {
        bridge.blitIcon(guiGraphics, location, x, y, size, textureSize, color);
    }

    @Override
    public void selfAvatar(int x, int y, int size) {
        bridge.drawSelfFace(guiGraphics, x, y, size);
    }
}
