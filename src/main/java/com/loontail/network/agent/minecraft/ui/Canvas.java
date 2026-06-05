package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.minecraft.MinecraftBridge;

import java.util.UUID;

/**
 * The overlay's drawing surface for one frame: thin wrappers over the
 * {@link MinecraftBridge} that draw rectangles, sharp panels and button boxes, text
 * (with measurement and ellipsis), avatars and a scissor clip. Components draw
 * through a {@code Canvas} and never touch reflection. Methods throw on a binding
 * failure; the overlay wraps each frame so a failure disables the UI, never crashes.
 */
final class Canvas {

    private static final String ELLIPSIS = "...";

    private final MinecraftBridge bridge;
    private final Object guiGraphics;
    private final Object font;

    Canvas(MinecraftBridge bridge, Object guiGraphics, Object font) {
        this.bridge = bridge;
        this.guiGraphics = guiGraphics;
        this.font = font;
    }

    // --- Rectangles + panels ----------------------------------------------

    /** Filled rectangle at (x,y) of size w×h. */
    void rect(int x, int y, int width, int height, int color) throws Exception {
        if (width <= 0 || height <= 0) {
            return;
        }
        bridge.fill(guiGraphics, x, y, x + width, y + height, color);
    }

    void hline(int x, int y, int width, int color) throws Exception {
        rect(x, y, width, 1, color);
    }

    /** A sharp panel: a 1px {@code border} frame with a {@code fill} inset by 1px. */
    void panel(int x, int y, int width, int height, int fill, int border) throws Exception {
        rect(x, y, width, height, border);
        rect(x + 1, y + 1, width - 2, height - 2, fill);
    }

    /**
     * A sharp button-style box (the dark Minecraft-button look): a {@code frame}
     * border, a {@code face} fill, and a 1px top {@code light} highlight + 1px bottom
     * {@code dark} shadow bevel. Pass {@code 0} for {@code light}/{@code dark} to skip
     * the bevel (e.g. a flat, disabled button).
     */
    void bevelBox(int x, int y, int width, int height, int face, int frame, int light, int dark)
            throws Exception {
        rect(x, y, width, height, frame);
        rect(x + 1, y + 1, width - 2, height - 2, face);
        if (light != 0) {
            rect(x + 1, y + 1, width - 2, 1, light);
        }
        if (dark != 0) {
            rect(x + 1, y + height - 2, width - 2, 1, dark);
        }
    }

    // --- Text --------------------------------------------------------------

    int textWidth(String text) throws Exception {
        return text == null ? 0 : bridge.fontWidth(font, text);
    }

    void text(String text, int x, int y, int color) throws Exception {
        bridge.drawString(guiGraphics, font, text == null ? "" : text, x, y, color, true);
    }

    /** Draw text clipped with an ellipsis to {@code maxWidth} pixels. */
    void textClipped(String text, int x, int y, int maxWidth, int color) throws Exception {
        text(ellipsize(text, maxWidth), x, y, color);
    }

    void textCentered(String text, int centerX, int y, int color) throws Exception {
        text(text, centerX - textWidth(text) / 2, y, color);
    }

    /** Truncate with an ellipsis so the result fits within {@code maxWidth} pixels. */
    String ellipsize(String text, int maxWidth) throws Exception {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0 || textWidth(text) <= maxWidth) {
            return text;
        }
        int limit = maxWidth - textWidth(ELLIPSIS);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (textWidth(out.toString() + text.charAt(i)) > limit) {
                break;
            }
            out.append(text.charAt(i));
        }
        return out + ELLIPSIS;
    }

    // --- Clipping + avatars ------------------------------------------------

    void pushClip(int x, int y, int width, int height) throws Exception {
        bridge.enableScissor(guiGraphics, x, y, x + width, y + height);
    }

    void popClip() throws Exception {
        bridge.disableScissor(guiGraphics);
    }

    /** Raise the draw layer so the overlay renders above the menu's text and fills. */
    void pushLayer(double z) throws Exception {
        bridge.pushZ(guiGraphics, z);
    }

    void popLayer() throws Exception {
        bridge.popZ(guiGraphics);
    }

    void avatar(UUID uuid, String name, int x, int y, int size) {
        bridge.drawFace(guiGraphics, uuid, name, x, y, size);
    }

    /** Blit a registered icon texture at (x,y), size×size, tinted by ARGB {@code color}. */
    void blitIcon(Object location, int x, int y, int size, int textureSize, int color) throws Exception {
        bridge.blitIcon(guiGraphics, location, x, y, size, textureSize, color);
    }

    void selfAvatar(int x, int y, int size) {
        bridge.drawSelfFace(guiGraphics, x, y, size);
    }
}
