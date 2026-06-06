package com.loontail.network.core.model;

import java.util.Locale;

/**
 * The mod loader a client runs under, exchanged with the service as a lowercase wire string
 * ({@code vanilla}, {@code fabric}, {@code quilt}, {@code forge}, {@code neoforge}) — or
 * {@code unknown} when the running loader can't be identified. Used to gate world joins: two
 * players must share a loader (and version) to play together, and an {@code UNKNOWN} loader
 * never matches because it can't be verified.
 */
public enum Loader {
    VANILLA("vanilla", "Vanilla"),
    FABRIC("fabric", "Fabric"),
    QUILT("quilt", "Quilt"),
    FORGE("forge", "Forge"),
    NEOFORGE("neoforge", "NeoForge"),
    UNKNOWN("unknown", "Unknown loader");

    private final String wireValue;
    private final String displayName;

    Loader(String wireValue, String displayName) {
        this.wireValue = wireValue;
        this.displayName = displayName;
    }

    public String wireValue() {
        return wireValue;
    }

    /** A human-facing label for the overlay (e.g. {@code "NeoForge"}). */
    public String displayName() {
        return displayName;
    }

    /** Map a wire value to a loader; {@code null}, blank, or an unrecognized value → {@link #UNKNOWN}. */
    public static Loader fromWire(String value) {
        if (value == null) {
            return UNKNOWN;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "vanilla" -> VANILLA;
            case "fabric" -> FABRIC;
            case "quilt" -> QUILT;
            case "forge" -> FORGE;
            case "neoforge" -> NEOFORGE;
            default -> UNKNOWN;
        };
    }
}
