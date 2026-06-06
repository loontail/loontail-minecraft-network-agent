package com.loontail.network.core.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The wire contract with the service: every enum round-trips through its wire value,
 * unknown/null wire values fall back to {@code OFFLINE} (so a mismatch downgrades rather
 * than crashes), and {@code isInWorld()} is true only for {@code IN_WORLD}/{@code JOINABLE}.
 */
class NetworkStatusWireTest {

    @Test
    void roundTripsWireValuesAndFallsBackToOffline() {
        for (NetworkStatus status : NetworkStatus.values()) {
            assertEquals(status, NetworkStatus.fromWire(status.wireValue()),
                    "round-trips via wire value: " + status);
        }
        assertEquals(NetworkStatus.OFFLINE, NetworkStatus.fromWire(null), "null -> OFFLINE");
        assertEquals(NetworkStatus.OFFLINE, NetworkStatus.fromWire("garbage"), "garbage -> OFFLINE");
        assertEquals(NetworkStatus.OFFLINE, NetworkStatus.fromWire(""), "empty -> OFFLINE");

        assertTrue(NetworkStatus.IN_WORLD.isInWorld(), "IN_WORLD isInWorld");
        assertTrue(NetworkStatus.JOINABLE.isInWorld(), "JOINABLE isInWorld");
        assertFalse(NetworkStatus.ONLINE.isInWorld(), "ONLINE is not isInWorld");
        assertFalse(NetworkStatus.OFFLINE.isInWorld(), "OFFLINE is not isInWorld");
    }
}
