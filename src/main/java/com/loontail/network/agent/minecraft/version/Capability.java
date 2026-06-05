package com.loontail.network.agent.minecraft.version;

/**
 * A user-facing Minecraft-integration feature whose availability depends on the
 * running version. The agent checks {@code supports(capability)} before using one;
 * if the version can't provide it, only that capability is disabled — Minecraft
 * keeps running and the rest of the UI works (see safe mode in the README).
 *
 * <p>Each capability maps to the {@link FeatureGroup} of bindings it needs, so
 * "can the version do X" reduces to "did X's bindings resolve". The pure-network
 * features (bootstrap, session token, heartbeat, friends, join flow, relay) are
 * <strong>not</strong> listed here: they live in {@code core},
 * never touch Minecraft classes, and are therefore version-independent — always
 * available once the service connection is up.
 */
public enum Capability {

    /** The in-game immediate-mode overlay panel. */
    IN_GAME_UI(FeatureGroup.CORE),

    /** Minecraft `SystemToast` notifications. */
    TOASTS(FeatureGroup.CORE),

    /** Consuming clicks/keys/chars in the overlay (event-object accessors on 1.21.9+). */
    OVERLAY_INPUT(FeatureGroup.INPUT),

    /** Player skin-face avatars. */
    AVATARS(FeatureGroup.AVATARS),

    /** Auto-opening the world to LAN and advertising it (hosting). */
    WORLD_HOSTING(FeatureGroup.INTEGRATED_SERVER),

    /** Auto Direct-Connecting to a friend's world over the relay loopback. */
    AUTO_JOIN(FeatureGroup.DIRECT_CONNECT),

    /** Rasterised PNG icon textures for the overlay (else pixel-drawn icons). */
    TEXTURE_ICONS(FeatureGroup.TEXTURE_ICONS),

    /** The vanilla UI click sound on button presses (else silent). */
    SOUND(FeatureGroup.SOUND);

    private final FeatureGroup requiredGroup;

    Capability(FeatureGroup requiredGroup) {
        this.requiredGroup = requiredGroup;
    }

    /** The binding group that must resolve for this capability to be available. */
    public FeatureGroup requiredGroup() {
        return requiredGroup;
    }
}
