package com.loontail.network.agent.minecraft.ui;

import java.util.UUID;

/**
 * The overlay's drawing surface for one frame: the narrow set of primitive ops the UI
 * draws through — filled rectangles, text (with measurement), a scissor clip, a z-layer
 * push/pop, avatars and tinted icons — plus the screen metrics. Components (the entry
 * bar, modals, {@link RowList}) draw against this interface and never touch reflection,
 * so their layout/hit-test/draw-order logic can run offline against a fake.
 *
 * <p>The sharp panels, button boxes and clipped/centred text are composition over the
 * primitives and ship as default methods here, so a fake implementing only the
 * primitives exercises the whole widget toolkit. {@link Canvas} is the sole production
 * implementation, wrapping {@code McClient}; it throws on a binding failure and the
 * overlay wraps each frame so a failure disables the UI, never crashes.
 */
interface Surface {

    String ELLIPSIS = "...";

    // --- Screen metrics ----------------------------------------------------

    int width();

    int height();

    // --- Rectangles --------------------------------------------------------

    /** Filled rectangle at (x,y) of size w×h. */
    void rect(int x, int y, int width, int height, int color) throws Exception;

    // --- Text --------------------------------------------------------------

    int textWidth(String text) throws Exception;

    void text(String text, int x, int y, int color) throws Exception;

    // --- Clipping + layering -----------------------------------------------

    void pushClip(int x, int y, int width, int height) throws Exception;

    void popClip() throws Exception;

    /** Raise the draw layer so the overlay renders above the menu's text and fills. */
    void pushLayer(double z) throws Exception;

    void popLayer() throws Exception;

    // --- Avatars + icons ---------------------------------------------------

    void avatar(UUID uuid, String name, int x, int y, int size);

    void selfAvatar(int x, int y, int size);

    /** Blit a registered icon texture at (x,y), size×size, tinted by ARGB {@code color}. */
    void blitIcon(Object location, int x, int y, int size, int textureSize, int color) throws Exception;

    // --- Composite helpers (composition over the primitives above) ---------

    default void hline(int x, int y, int width, int color) throws Exception {
        rect(x, y, width, 1, color);
    }

    /** A sharp panel: a 1px {@code border} frame with a {@code fill} inset by 1px. */
    default void panel(int x, int y, int width, int height, int fill, int border) throws Exception {
        rect(x, y, width, height, border);
        rect(x + 1, y + 1, width - 2, height - 2, fill);
    }

    /**
     * A sharp button-style box (the dark Minecraft-button look): a {@code frame}
     * border, a {@code face} fill, and a 1px top {@code light} highlight + 1px bottom
     * {@code dark} shadow bevel. Pass {@code 0} for {@code light}/{@code dark} to skip
     * the bevel (e.g. a flat, disabled button).
     */
    default void bevelBox(int x, int y, int width, int height, int face, int frame, int light, int dark)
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

    /** Draw text clipped with an ellipsis to {@code maxWidth} pixels. */
    default void textClipped(String text, int x, int y, int maxWidth, int color) throws Exception {
        text(ellipsize(text, maxWidth), x, y, color);
    }

    default void textCentered(String text, int centerX, int y, int color) throws Exception {
        text(text, centerX - textWidth(text) / 2, y, color);
    }

    /**
     * Truncate with an ellipsis so the result fits within {@code maxWidth} pixels.
     * Width is accumulated per appended char in a single forward pass — Minecraft's font
     * advances are additive, so this is output-identical to measuring the whole prefix
     * each step but drops the O(n²) per-char String rebuild (audit mc-ui-overlay#52).
     */
    default String ellipsize(String text, int maxWidth) throws Exception {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0 || textWidth(text) <= maxWidth) {
            return text;
        }
        int limit = maxWidth - textWidth(ELLIPSIS);
        StringBuilder out = new StringBuilder();
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            int charWidth = textWidth(String.valueOf(text.charAt(i)));
            if (width + charWidth > limit) {
                break;
            }
            out.append(text.charAt(i));
            width += charWidth;
        }
        return out + ELLIPSIS;
    }
}
