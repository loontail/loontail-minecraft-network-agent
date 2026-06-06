package com.loontail.network.agent.minecraft.ui;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.model.NetworkStatus;

import org.junit.jupiter.api.Test;

/**
 * Encodes the palette's design rules as a regression guard: the chrome is monochrome
 * (greyscale), the status accents are coloured, blends are translucent and everything
 * else is fully opaque. {@code statusColor} covers every {@link NetworkStatus}.
 */
class ThemeTest {

    @Test
    void paletteFollowsTheMonochromeChromeAndColouredStatusRules() {
        // Chrome surfaces/text/controls are greyscale (R == G == B).
        int[] greyscale = {
                Theme.PANEL, Theme.PANEL_HEADER, Theme.FIELD, Theme.BORDER, Theme.FRAME,
                Theme.BTN, Theme.BTN_HOVER, Theme.BTN_PRIMARY, Theme.BTN_PRIMARY_HOVER, Theme.BTN_DISABLED,
                Theme.TEXT, Theme.TEXT_MUTED, Theme.TEXT_FAINT, Theme.TEXT_DISABLED, Theme.FOCUS,
                Theme.SCROLLBAR, Theme.OFFLINE, Theme.SWITCH_KNOB_ON, Theme.SWITCH_KNOB_OFF,
                Theme.ON_OP, Theme.ON_BADGE,
        };
        for (int color : greyscale) {
            assertTrue(isOpaque(color), "chrome colour is opaque: " + hex(color));
            assertTrue(isGrey(color), "chrome colour is monochrome (R==G==B): " + hex(color));
        }

        // Status accents carry hue (the only colour in the UI).
        int[] coloured = {
                Theme.ONLINE, Theme.IN_WORLD, Theme.JOINABLE, Theme.OP, Theme.BADGE, Theme.SWITCH_ON,
        };
        for (int color : coloured) {
            assertTrue(isOpaque(color), "status colour is opaque: " + hex(color));
            assertFalse(isGrey(color), "status colour carries hue (not grey): " + hex(color));
        }

        // Blends are intentionally translucent.
        int[] translucent = {
                Theme.SCRIM, Theme.DIVIDER, Theme.ROW_HOVER, Theme.BEVEL_LIGHT, Theme.BEVEL_DARK,
        };
        for (int color : translucent) {
            assertFalse(isOpaque(color), "blend colour is translucent: " + hex(color));
        }

        // Every status maps to an opaque colour.
        for (NetworkStatus status : NetworkStatus.values()) {
            assertTrue(isOpaque(Theme.statusColor(status)), "statusColor opaque for " + status);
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
