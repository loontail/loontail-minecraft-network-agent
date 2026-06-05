package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.test.Assert;
import com.loontail.network.core.model.NetworkStatus;

/**
 * Encodes the palette's design rules as a regression guard: the chrome is monochrome
 * (greyscale), the status accents are coloured, blends are translucent and everything
 * else is fully opaque. {@code statusColor} covers every {@link NetworkStatus}.
 */
public final class ThemeTest {

    public static void run() {
        // Chrome surfaces/text/controls are greyscale (R == G == B).
        int[] greyscale = {
                Theme.PANEL, Theme.PANEL_HEADER, Theme.FIELD, Theme.BORDER, Theme.FRAME,
                Theme.BTN, Theme.BTN_HOVER, Theme.BTN_PRIMARY, Theme.BTN_PRIMARY_HOVER, Theme.BTN_DISABLED,
                Theme.TEXT, Theme.TEXT_MUTED, Theme.TEXT_FAINT, Theme.TEXT_DISABLED, Theme.FOCUS,
                Theme.SCROLLBAR, Theme.OFFLINE, Theme.SWITCH_KNOB_ON, Theme.SWITCH_KNOB_OFF,
                Theme.ON_OP, Theme.ON_BADGE,
        };
        for (int color : greyscale) {
            Assert.isTrue(isOpaque(color), "chrome colour is opaque: " + hex(color));
            Assert.isTrue(isGrey(color), "chrome colour is monochrome (R==G==B): " + hex(color));
        }

        // Status accents carry hue (the only colour in the UI).
        int[] coloured = {
                Theme.ONLINE, Theme.IN_WORLD, Theme.JOINABLE, Theme.OP, Theme.BADGE, Theme.SWITCH_ON,
        };
        for (int color : coloured) {
            Assert.isTrue(isOpaque(color), "status colour is opaque: " + hex(color));
            Assert.isFalse(isGrey(color), "status colour carries hue (not grey): " + hex(color));
        }

        // Blends are intentionally translucent.
        int[] translucent = {
                Theme.SCRIM, Theme.DIVIDER, Theme.ROW_HOVER, Theme.BEVEL_LIGHT, Theme.BEVEL_DARK,
        };
        for (int color : translucent) {
            Assert.isFalse(isOpaque(color), "blend colour is translucent: " + hex(color));
        }

        // Every status maps to an opaque colour.
        for (NetworkStatus status : NetworkStatus.values()) {
            Assert.isTrue(isOpaque(Theme.statusColor(status)), "statusColor opaque for " + status);
        }
    }

    private static boolean isOpaque(int argb) {
        return ((argb >>> 24) & 0xFF) == 0xFF;
    }

    private static boolean isGrey(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        return r == g && g == b;
    }

    private static String hex(int argb) {
        return String.format("0x%08X", argb);
    }
}
