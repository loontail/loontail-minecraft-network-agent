package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;

/**
 * The overlay's stateless widget kit (ADR-0018): the dark Minecraft-native buttons, icon
 * buttons, toggle switches, search field and scrollbar. One {@code Widgets} is built per
 * render frame over a {@link Surface}, the frame's pointer position, a hotspot sink and the
 * {@link Icons} texture set; it owns no controller and reaches no reflection, so its draw +
 * hit-test logic runs offline against a fake. Frame state (the modal kind, focus, the
 * hotspot list) stays on {@link NetworkOverlay}; the only state threaded through here is the
 * scroll cursor, which persists across frames and so is passed in as a shared {@link Scroll}.
 */
final class Widgets {

    /** Where a drawn widget registers its clickable bounds (the controller's hotspot list). */
    interface Hotspots {
        void add(Rect bounds, boolean enabled, Runnable onClick);
    }

    /** The scroll cursor of the open list; persists across frames, so it is overlay-owned. */
    static final class Scroll {
        private int scroll;
        private int maxScroll;

        int scroll() {
            return scroll;
        }

        void scrollBy(int delta) {
            scroll = clamp(scroll - delta, 0, maxScroll);
        }

        void reset() {
            scroll = 0;
            maxScroll = 0;
        }

        /** Recompute the max scroll for the current content/viewport and re-clamp. */
        void setContentHeight(int contentHeight, int viewHeight) {
            maxScroll = Math.max(0, contentHeight - viewHeight);
            scroll = clamp(scroll, 0, maxScroll);
        }

        int maxScroll() {
            return maxScroll;
        }
    }

    private final Surface canvas;
    private final int pointerX;
    private final int pointerY;
    private final Hotspots hotspots;
    private final Icons icons;
    private final Scroll scroll;

    Widgets(Surface canvas, int pointerX, int pointerY, Hotspots hotspots, Icons icons, Scroll scroll) {
        this.canvas = canvas;
        this.pointerX = pointerX;
        this.pointerY = pointerY;
        this.hotspots = hotspots;
        this.icons = icons;
        this.scroll = scroll;
    }

    Surface canvas() {
        return canvas;
    }

    int pointerX() {
        return pointerX;
    }

    int pointerY() {
        return pointerY;
    }

    boolean hover(Rect bounds) {
        return bounds.contains(pointerX, pointerY);
    }

    void addHotspot(Rect bounds, boolean enabled, Runnable onClick) {
        hotspots.add(bounds, enabled, onClick);
    }

    int scroll() {
        return scroll.scroll();
    }

    void setContentHeight(int contentHeight, int viewHeight) {
        scroll.setContentHeight(contentHeight, viewHeight);
    }

    /**
     * A labelled dark Minecraft-style button: a hard frame, a flat face (brighter when
     * primary or hovered) and a 1px top-highlight / bottom-shadow bevel. Monochrome —
     * hierarchy comes from face brightness, not colour. Draws and hit-tests.
     */
    void button(Rect rect, String label, boolean primary, boolean enabled, Runnable onClick)
            throws Exception {
        boolean hovered = enabled && hover(rect);
        int face = !enabled ? Theme.BTN_DISABLED
                : primary ? (hovered ? Theme.BTN_PRIMARY_HOVER : Theme.BTN_PRIMARY)
                : (hovered ? Theme.BTN_HOVER : Theme.BTN);
        canvas.bevelBox(rect.x(), rect.y(), rect.width(), rect.height(), face, Theme.FRAME,
                enabled ? Theme.BEVEL_LIGHT : 0, enabled ? Theme.BEVEL_DARK : 0);
        canvas.textCentered(canvas.ellipsize(label, rect.width() - 6), rect.centerX(),
                rect.y() + (rect.height() - 8) / 2, enabled ? Theme.TEXT : Theme.TEXT_MUTED);
        if (enabled && onClick != null) {
            addHotspot(rect, true, onClick);
        }
    }

    /**
     * A minimal icon button (✕ and the like) — NOT a Minecraft button: just the glyph
     * with a hover highlight, no frame or bevel. A "✕" glyph uses the close icon.
     */
    void iconButton(Rect rect, String glyph, boolean enabled, Runnable onClick) throws Exception {
        boolean hovered = enabled && hover(rect);
        if (hovered) {
            canvas.rect(rect.x(), rect.y(), rect.width(), rect.height(), Theme.BTN_HOVER);
        }
        int color = !enabled ? Theme.TEXT_DISABLED : hovered ? Theme.TEXT : Theme.TEXT_MUTED;
        if ("✕".equals(glyph)) {
            icons.draw(canvas, "close", rect.centerX(), rect.centerY(), 10, color);
        } else {
            canvas.textCentered(glyph, rect.centerX(), rect.y() + (rect.height() - 8) / 2, color);
        }
        if (enabled && onClick != null) {
            addHotspot(rect, true, onClick);
        }
    }

    /**
     * A settings row: a label on the left and a sharp on/off toggle switch on the
     * right. The whole row is clickable (and hover-highlights). Monochrome — on shows a
     * light track with a dark knob on the right, off a dark track with a light knob left.
     */
    void toggleSwitch(Rect row, String label, boolean on, Runnable onToggle) throws Exception {
        int pad = Theme.PAD;
        boolean hovered = hover(row);
        if (hovered) {
            canvas.rect(row.x() + 4, row.y(), row.width() - 8, row.height(), Theme.ROW_HOVER);
        }
        int trackW = 28;
        int trackH = 16;
        int trackX = row.right() - pad - trackW;
        int trackY = row.y() + (row.height() - trackH) / 2;
        int labelX = row.x() + pad;
        canvas.textClipped(label, labelX, row.y() + (row.height() - 8) / 2, trackX - labelX - 8,
                hovered ? Theme.TEXT : Theme.TEXT_MUTED);
        // Track: a hard frame around a face whose brightness flips with state.
        canvas.rect(trackX, trackY, trackW, trackH, Theme.FRAME);
        canvas.rect(trackX + 1, trackY + 1, trackW - 2, trackH - 2, on ? Theme.SWITCH_ON : Theme.FIELD);
        // The knob (a chunky thumb) slides left (off) / right (on), in the shade
        // opposite the track so it stays crisp against the flipping track.
        int knob = trackH - 4;
        int knobY = trackY + 2;
        int knobX = on ? trackX + trackW - 2 - knob : trackX + 2;
        canvas.rect(knobX, knobY, knob, knob, on ? Theme.SWITCH_KNOB_ON : Theme.SWITCH_KNOB_OFF);
        addHotspot(row, true, onToggle);
    }

    /**
     * The search field for the friends modal: draws text/placeholder/caret. The whole
     * field is a hotspot that runs {@code onFocus} when clicked.
     */
    void searchField(Rect rect, String query, boolean focused, Runnable onFocus) throws Exception {
        canvas.panel(rect.x(), rect.y(), rect.width(), rect.height(), Theme.FIELD,
                focused ? Theme.FOCUS : Theme.BORDER);
        int textX = rect.x() + 6;
        int textY = rect.y() + (rect.height() - 8) / 2;
        String text = query == null ? "" : query;
        if (text.isEmpty() && !focused) {
            canvas.textClipped(Lang.t("loontail.network.find.placeholder"), textX, textY,
                    rect.width() - 12, Theme.TEXT_FAINT);
        } else {
            String shown = canvas.ellipsize(text, rect.width() - 12);
            canvas.text(shown, textX, textY, Theme.TEXT);
            if (focused) {
                canvas.rect(textX + canvas.textWidth(shown) + 1, textY - 1, 1, 10, Theme.TEXT);
            }
        }
        addHotspot(rect, true, onFocus);
    }

    /** A thin scrollbar on the right edge of {@code view} when content overflows. */
    void scrollbar(Rect view, int contentHeight) throws Exception {
        if (contentHeight <= view.height()) {
            return;
        }
        // The scrollbar sits in the right padding (between the content edge and the
        // panel border), so row buttons can align flush with the content right edge.
        int trackX = view.right() - Theme.SCROLLBAR_W - 3;
        int thumbHeight = Math.max(12, view.height() * view.height() / contentHeight);
        int travel = view.height() - thumbHeight;
        int maxScroll = scroll.maxScroll();
        int thumbY = view.y() + (maxScroll == 0 ? 0 : travel * scroll.scroll() / maxScroll);
        canvas.rect(trackX, thumbY, Theme.SCROLLBAR_W, thumbHeight, Theme.SCROLLBAR);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
