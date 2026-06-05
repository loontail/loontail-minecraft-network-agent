package com.loontail.network.agent.minecraft.ui;

/**
 * Renders the shared chrome for a centred modal — the scrim, the panel, the title bar,
 * and the close button — and hands the clipped body region to the active
 * {@link OverlayModal} ({@link FriendsModal}/{@link ActivityModal}/{@link WorldModal}).
 * Owns the modal instances; {@link NetworkOverlay} decides which {@link
 * NetworkOverlay.ModalKind} is open and stores the returned panel rect for hit-testing.
 * Pure rendering on the render thread, drawing through the {@link Canvas}.
 */
final class ModalShell {

    private final NetworkOverlay overlay;
    private final Icons icons;
    private final OverlayModal friendsModal = new FriendsModal();
    private final OverlayModal activityModal = new ActivityModal();
    private final OverlayModal worldModal = new WorldModal();

    ModalShell(NetworkOverlay overlay, Icons icons) {
        this.overlay = overlay;
        this.icons = icons;
    }

    /** Draw the modal chrome + the active modal's body; returns the panel rect for hit-testing. */
    Rect draw(Surface canvas, NetworkOverlay.ModalKind kind) throws Exception {
        int screenWidth = canvas.width();
        int screenHeight = canvas.height();
        canvas.rect(0, 0, screenWidth, screenHeight, Theme.SCRIM);

        int width = clamp(screenWidth - 48, 220, 320);
        int height = clamp(screenHeight - 48, 140, 240);
        int x = (screenWidth - width) / 2;
        int y = (screenHeight - height) / 2;
        Rect panel = new Rect(x, y, width, height);
        canvas.panel(x, y, width, height, Theme.PANEL, Theme.BORDER);
        canvas.hline(x + 1, y + 1, width - 2, Theme.BEVEL_LIGHT);

        // Header.
        canvas.rect(x + 1, y + 1, width - 2, Theme.TITLE_H - 1, Theme.PANEL_HEADER);
        canvas.hline(x + 1, y + Theme.TITLE_H, width - 2, Theme.BORDER);
        OverlayModal active = activeModal(kind);
        canvas.text(active.title(overlay), x + Theme.PAD, y + (Theme.TITLE_H - 8) / 2, Theme.TEXT);
        // Close: a 12px X whose right edge sits on the body content edge (search field /
        // row buttons share this margin). The square hover area is centred on the icon
        // so its padding is symmetric on every side.
        int rightEdge = x + width - 1 - Theme.PAD;
        int closeIconSize = 12;
        int closeCenterX = rightEdge - closeIconSize / 2;
        int closeCenterY = y + Theme.TITLE_H / 2;
        int closeBox = closeIconSize + 6;
        Rect close = new Rect(closeCenterX - closeBox / 2, closeCenterY - closeBox / 2, closeBox, closeBox);
        boolean closeHover = overlay.hover(close);
        if (closeHover) {
            canvas.rect(close.x(), close.y(), close.width(), close.height(), Theme.BTN_HOVER);
        }
        int closeColor = closeHover ? Theme.TEXT : Theme.TEXT_MUTED;
        icons.draw(canvas, "close", closeCenterX, closeCenterY, closeIconSize, closeColor);
        overlay.addHotspot(close, true, overlay::close);

        Rect body = new Rect(x + 1, y + Theme.TITLE_H + 1, width - 2, height - Theme.TITLE_H - 2);
        canvas.pushClip(body.x(), body.y(), body.width(), body.height());
        try {
            active.render(overlay, canvas, body);
        } finally {
            canvas.popClip();
        }
        return panel;
    }

    private OverlayModal activeModal(NetworkOverlay.ModalKind kind) {
        return switch (kind) {
            case ACTIVITY -> activityModal;
            case WORLD -> worldModal;
            default -> friendsModal;
        };
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
