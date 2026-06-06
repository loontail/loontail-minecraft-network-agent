package com.loontail.network.agent.minecraft.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A scrollable list of avatar rows shared by the modals. Each {@link Row} has a
 * name, an optional second line (a coloured status or a muted subtitle) and
 * right-aligned {@link Action} buttons. The list clips and scrolls within its region
 * and draws a scrollbar when the content overflows; per-row hover is highlighted and
 * action buttons are drawn and hit-tested through the {@link Widgets} kit.
 */
final class RowList {

    private RowList() {
    }

    /** A right-aligned action button on a row. */
    static final class Action {
        final String label;
        final boolean primary;
        final boolean enabled;
        final boolean icon;
        final Runnable onClick;

        Action(String label, boolean primary, boolean enabled, boolean icon, Runnable onClick) {
            this.label = label;
            this.primary = primary;
            this.enabled = enabled;
            this.icon = icon;
            this.onClick = onClick;
        }

        static Action text(String label, boolean primary, boolean enabled, Runnable onClick) {
            return new Action(label, primary, enabled, false, onClick);
        }

        static Action disabled(String label) {
            return new Action(label, false, false, false, null);
        }
    }

    static final class Row {
        String name;
        UUID avatar;
        String secondLine;
        int secondLineColor = Theme.TEXT_MUTED;
        boolean dot;
        String badge;
        final List<Action> actions = new ArrayList<>();

        static Row of(String name, UUID avatar) {
            Row row = new Row();
            row.name = name;
            row.avatar = avatar;
            return row;
        }

        Row second(String text, int color, boolean withDot) {
            this.secondLine = text;
            this.secondLineColor = color;
            this.dot = withDot;
            return this;
        }

        /** A small accent pill drawn on the second line (e.g. "OP"). */
        Row badge(String text) {
            this.badge = text;
            return this;
        }
    }

    /** Draw a centred muted empty-state message in {@code region} (the 4× modal empty block). */
    static void empty(Widgets widgets, Rect region, String message) throws Exception {
        widgets.canvas().textCentered(message, region.centerX(),
                region.y() + region.height() / 2 - 4, Theme.TEXT_MUTED);
    }

    /** Draw the scrollable list of {@code rows} inside {@code region}. */
    static void draw(Widgets widgets, Rect region, List<Row> rows) throws Exception {
        Surface canvas = widgets.canvas();
        int rowHeight = Theme.ROW_H;
        int contentHeight = rows.size() * rowHeight;
        widgets.setContentHeight(contentHeight, region.height());
        canvas.pushClip(region.x(), region.y(), region.width(), region.height());
        try {
            int top = region.y() - widgets.scroll();
            for (int i = 0; i < rows.size(); i++) {
                int rowY = top + i * rowHeight;
                if (rowY + rowHeight <= region.y() || rowY >= region.bottom()) {
                    continue;
                }
                drawRow(widgets, region, rows.get(i), rowY, rowHeight);
            }
        } finally {
            canvas.popClip();
        }
        widgets.scrollbar(region, contentHeight);
    }

    private static void drawRow(Widgets widgets, Rect region, Row row, int y, int height)
            throws Exception {
        Surface canvas = widgets.canvas();
        int pad = Theme.PAD;
        int x = region.x() + pad;
        boolean hovered = widgets.pointerY() >= y && widgets.pointerY() < y + height
                && widgets.pointerX() >= region.x() && widgets.pointerX() < region.right();
        if (hovered) {
            canvas.rect(region.x() + 4, y + 1, region.width() - 8, height - 2, Theme.ROW_HOVER);
        }
        canvas.avatar(row.avatar, row.name, x, y + (height - Theme.AVATAR) / 2, Theme.AVATAR);
        int textX = x + Theme.AVATAR + 6;

        // Buttons are laid out right-to-left, flush with the content's right edge (the
        // same edge as the search field). The scrollbar lives in the right padding, so
        // it never pushes the buttons inward.
        int rightEdge = region.right() - pad;
        int cursor = rightEdge;
        int buttonY = y + (height - Theme.BTN_H) / 2;
        int textRight = rightEdge;
        for (int i = row.actions.size() - 1; i >= 0; i--) {
            Action action = row.actions.get(i);
            int width = action.icon ? Theme.BTN_H : Math.max(40, canvas.textWidth(action.label) + 10);
            int left = cursor - width;
            Rect bounds = new Rect(left, buttonY, width, Theme.BTN_H);
            if (action.icon) {
                widgets.iconButton(bounds, action.label, action.enabled, action.onClick);
            } else {
                widgets.button(bounds, action.label, action.primary, action.enabled, action.onClick);
            }
            textRight = left - 6;
            cursor = left - 4;
        }

        int nameMax = textRight - textX;
        if (row.secondLine != null) {
            // Name (line 1), with an optional role tag (e.g. OP) right after the name.
            if (row.badge != null) {
                int tagWidth = canvas.textWidth(row.badge) + 6;
                String shownName = canvas.ellipsize(row.name, nameMax - tagWidth - 4);
                canvas.text(shownName, textX, y + 5, Theme.TEXT);
                int tagX = textX + canvas.textWidth(shownName) + 4;
                canvas.rect(tagX, y + 3, tagWidth, 11, Theme.OP);
                canvas.textCentered(row.badge, tagX + tagWidth / 2, y + 5, Theme.ON_OP);
            } else {
                canvas.textClipped(row.name, textX, y + 5, nameMax, Theme.TEXT);
            }
            // Status (line 2): a coloured dot + the status text.
            int lineX = textX;
            if (row.dot) {
                canvas.rect(textX, y + 17, 4, 4, row.secondLineColor);
                lineX = textX + 7;
            }
            canvas.textClipped(row.secondLine, lineX, y + 16, textRight - lineX, row.secondLineColor);
        } else {
            canvas.textClipped(row.name, textX, y + (height - 8) / 2, nameMax, Theme.TEXT);
        }
    }
}
