package com.loontail.network.agent.minecraft.ui;

/**
 * Renders the overlay's compact entry bar (top-left): the user chip (avatar + name),
 * the notifications chip with its unread badge, and — only while hosting a local
 * world — the world-settings chip. Each chip is a clickable hotspot that opens the
 * matching {@link OverlayModal}. Pure rendering on the render thread; it draws through
 * the {@link Canvas} and registers hotspots on the owning {@link NetworkOverlay}.
 */
final class EntryBar {

    private final NetworkOverlay overlay;
    private final Icons icons;

    EntryBar(NetworkOverlay overlay, Icons icons) {
        this.overlay = overlay;
        this.icons = icons;
    }

    void draw(Surface canvas) throws Exception {
        int x = Theme.PAD;
        int y = Theme.PAD;
        // User chip: avatar + name.
        String name = overlay.selfName();
        int nameWidth = Math.min(canvas.textWidth(name), 120);
        Rect chip = new Rect(x, y, 8 + Theme.CHIP_AVATAR + 5 + nameWidth + 8, Theme.CHIP_H);
        chipBackground(canvas, chip);
        canvas.selfAvatar(chip.x() + 8, chip.y() + (Theme.CHIP_H - Theme.CHIP_AVATAR) / 2, Theme.CHIP_AVATAR);
        canvas.textClipped(name, chip.x() + 8 + Theme.CHIP_AVATAR + 5, chip.y() + (Theme.CHIP_H - 8) / 2,
                nameWidth, Theme.TEXT);
        overlay.addHotspot(chip, true, () -> overlay.openModal(NetworkOverlay.ModalKind.FRIENDS));

        // Notifications chip + unread badge.
        Rect bell = new Rect(chip.right() + Theme.GAP, y, Theme.CHIP_H, Theme.CHIP_H);
        chipBackground(canvas, bell);
        int bellColor = overlay.hover(bell) ? Theme.TEXT : Theme.TEXT_MUTED;
        icons.draw(canvas, "bell", bell.centerX(), bell.y() + Theme.CHIP_H / 2, 14, bellColor);
        int inbox = overlay.data().inboxCount();
        if (inbox > 0) {
            String count = inbox > 9 ? "9+" : Integer.toString(inbox);
            int badgeWidth = canvas.textWidth(count) + 5;
            canvas.rect(bell.right() - badgeWidth + 1, bell.y() - 1, badgeWidth, 9, Theme.BADGE);
            canvas.textCentered(count, bell.right() - badgeWidth / 2 + 1, bell.y(), Theme.ON_BADGE);
        }
        overlay.addHotspot(bell, true, () -> overlay.openModal(NetworkOverlay.ModalKind.ACTIVITY));

        // World settings chip (only while hosting a local world).
        if (overlay.hostingNow()) {
            Rect world = new Rect(bell.right() + Theme.GAP, y, Theme.CHIP_H, Theme.CHIP_H);
            chipBackground(canvas, world);
            int worldColor = overlay.hover(world) ? Theme.TEXT : Theme.TEXT_MUTED;
            icons.draw(canvas, "settings", world.centerX(), world.y() + Theme.CHIP_H / 2, 14, worldColor);
            overlay.addHotspot(world, true, () -> overlay.openModal(NetworkOverlay.ModalKind.WORLD));
        }
    }

    private void chipBackground(Surface canvas, Rect chip) throws Exception {
        canvas.bevelBox(chip.x(), chip.y(), chip.width(), chip.height(),
                overlay.hover(chip) ? Theme.BTN_HOVER : Theme.BTN, Theme.FRAME, Theme.BEVEL_LIGHT,
                Theme.BEVEL_DARK);
    }
}
