package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.core.model.NetworkStatus;

/**
 * The overlay's monochrome visual language: a sharp (un-rounded), black-and-white
 * theme that reads as "dark Minecraft". Surfaces are flat greyscale panels with a
 * 1px frame; text buttons look like a dark vanilla button (hard frame + a 1px top
 * highlight and bottom shadow bevel); status is conveyed by brightness, never hue.
 * One source of truth so every modal, row and button stays consistent.
 */
final class Theme {

    private Theme() {
    }

    // Backdrop.
    static final int SCRIM = 0xC0_000000;           // dim behind a modal

    // Surfaces (flat greyscale).
    static final int PANEL = 0xFF_141414;           // modal body
    static final int PANEL_HEADER = 0xFF_1C1C1C;    // modal title bar
    static final int FIELD = 0xFF_0D0D0D;           // input / recessed area
    static final int BORDER = 0xFF_363636;          // 1px panel/field frame (grey)
    static final int FRAME = 0xFF_000000;           // hard 1px button/chip frame (black)
    static final int DIVIDER = 0x18_FFFFFF;
    static final int ROW_HOVER = 0x14_FFFFFF;
    static final int SCROLLBAR = 0xFF_4A4A4A;

    // Bevel overlays (translucent, layered over any face — the dark-button look).
    static final int BEVEL_LIGHT = 0x33_FFFFFF;     // top 1px highlight
    static final int BEVEL_DARK = 0x55_000000;      // bottom 1px shadow

    // Buttons (dark Minecraft-style, monochrome).
    static final int BTN = 0xFF_2B2B2B;
    static final int BTN_HOVER = 0xFF_3A3A3A;
    static final int BTN_PRIMARY = 0xFF_4C4C4C;     // brighter face = stands out
    static final int BTN_PRIMARY_HOVER = 0xFF_5C5C5C;
    static final int BTN_DISABLED = 0xFF_242424;

    // Text (greyscale).
    static final int TEXT = 0xFF_F2F2F2;
    static final int TEXT_MUTED = 0xFF_A6A6A6;
    static final int TEXT_FAINT = 0xFF_6E6E6E;
    static final int TEXT_DISABLED = 0xFF_565656;

    // Focus ring for the search field (light, not coloured).
    static final int FOCUS = 0xFF_BFBFBF;

    // Toggle switch: OFF is a dark track with a dim grey knob on the left; ON lights the
    // track green with a white knob on the right — a clear, conventional on/off signal.
    static final int SWITCH_ON = 0xFF_5BD17C;       // on track (green = enabled)
    static final int SWITCH_KNOB_ON = 0xFF_F6F6F6;  // on knob (white)
    static final int SWITCH_KNOB_OFF = 0xFF_8A8A8A; // off knob (dim grey)

    // Status — the only colour in an otherwise monochrome UI (chrome stays grey).
    static final int ONLINE = 0xFF_5BD17C;          // online (green)
    static final int IN_WORLD = 0xFF_F2B44C;        // in their own world (orange)
    static final int JOINABLE = 0xFF_5B9CF0;        // joinable (blue)
    static final int OFFLINE = 0xFF_6E6E6E;         // offline (grey)

    // Operator pill: a soft purple badge with crisp white text.
    static final int OP = 0xFF_7B5DC4;
    static final int ON_OP = 0xFF_FFFFFF;

    // Notification count bubble: red with light text.
    static final int BADGE = 0xFF_E0564A;
    static final int ON_BADGE = 0xFF_F4F4F4;

    // Metrics (GUI pixels).
    static final int PAD = 10;                      // modal inner padding
    static final int GAP = 6;
    static final int TITLE_H = 26;                  // modal header height
    static final int ROW_H = 28;
    static final int BTN_H = 18;
    static final int FIELD_H = 18;
    static final int AVATAR = 16;                   // modal identity + list rows
    static final int CHIP_AVATAR = 12;              // compact entry-bar chip
    static final int CHIP_H = 22;                   // entry-bar chip height
    static final int SCROLLBAR_W = 3;

    static int statusColor(NetworkStatus status) {
        return switch (status) {
            case ONLINE -> ONLINE;
            case IN_WORLD -> IN_WORLD;
            case JOINABLE -> JOINABLE;
            case OFFLINE -> OFFLINE;
        };
    }
}
