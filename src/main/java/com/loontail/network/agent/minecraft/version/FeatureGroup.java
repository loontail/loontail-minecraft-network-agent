package com.loontail.network.agent.minecraft.version;

/**
 * A group of Minecraft bindings that succeeds or fails together. {@link #CORE}
 * must resolve for the in-game UI to run at all; every other group is best-effort
 * and degrades independently — if its bindings cannot be resolved on the running
 * version, only that one feature is disabled (with a logged warning), never the
 * whole UI and never a fallback window.
 */
public enum FeatureGroup {

    /** Panel drawing primitives and toasts. Mandatory. */
    CORE,

    /**
     * Reading the click/key/char values out of the version's input objects. On the
     * pre-1.21.9 input model the values are passed as primitives and no binding is
     * needed (this group is empty there); from 1.21.9 they arrive as event records
     * (KeyEvent/MouseButtonEvent/CharacterEvent) whose accessors must resolve for the
     * overlay to consume input. Degrades to "overlay renders but isn't clickable".
     */
    INPUT,

    /** Player skin-face avatars in rows and the identity header. */
    AVATARS,

    /** Reading/opening the integrated server to LAN and advertising it. */
    INTEGRATED_SERVER,

    /** Auto Direct-Connecting to a friend's world over the relay loopback. */
    DIRECT_CONNECT,

    /** Rasterised PNG icon textures (bell, settings, close). Degrades to pixel icons. */
    TEXTURE_ICONS,

    /** Vanilla UI click sound on button presses. Degrades to silent. */
    SOUND
}
