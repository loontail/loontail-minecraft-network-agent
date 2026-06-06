package com.loontail.network.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The loader wire contract: every value round-trips through its wire string, and unknown/null/legacy
 * values fall back to {@link Loader#UNKNOWN} (so a join is conservatively blocked, never crashed).
 */
class LoaderWireTest {

    @Test
    void roundTripsWireValues() {
        for (Loader loader : Loader.values()) {
            assertEquals(loader, Loader.fromWire(loader.wireValue()),
                    "round-trips via wire value: " + loader);
        }
    }

    @Test
    void unknownNullAndLegacyValuesFallBackToUnknown() {
        assertEquals(Loader.UNKNOWN, Loader.fromWire(null), "null -> UNKNOWN");
        assertEquals(Loader.UNKNOWN, Loader.fromWire(""), "empty -> UNKNOWN");
        assertEquals(Loader.UNKNOWN, Loader.fromWire("garbage"), "garbage -> UNKNOWN");
        assertEquals(Loader.UNKNOWN, Loader.fromWire("agent"),
                "the pre-detection hardcoded 'agent' value -> UNKNOWN");
    }

    @Test
    void wireParsingIsCaseInsensitiveAndTrimmed() {
        assertEquals(Loader.FABRIC, Loader.fromWire("FABRIC"));
        assertEquals(Loader.NEOFORGE, Loader.fromWire("  neoforge  "));
        assertEquals(Loader.QUILT, Loader.fromWire("Quilt"));
    }
}
