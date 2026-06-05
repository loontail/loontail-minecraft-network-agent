package com.loontail.network.core.model;

import com.loontail.network.agent.test.Assert;

/**
 * The wire contract with the service: every enum round-trips through its wire value,
 * unknown/null wire values fall back to {@code OFFLINE} (so a mismatch downgrades rather
 * than crashes), and {@code isInWorld()} is true only for {@code IN_WORLD}/{@code JOINABLE}.
 */
public final class NetworkStatusWireTest {

    public static void run() {
        for (NetworkStatus status : NetworkStatus.values()) {
            Assert.equals(status, NetworkStatus.fromWire(status.wireValue()),
                    "round-trips via wire value: " + status);
        }
        Assert.equals(NetworkStatus.OFFLINE, NetworkStatus.fromWire(null), "null -> OFFLINE");
        Assert.equals(NetworkStatus.OFFLINE, NetworkStatus.fromWire("garbage"), "garbage -> OFFLINE");
        Assert.equals(NetworkStatus.OFFLINE, NetworkStatus.fromWire(""), "empty -> OFFLINE");

        Assert.isTrue(NetworkStatus.IN_WORLD.isInWorld(), "IN_WORLD isInWorld");
        Assert.isTrue(NetworkStatus.JOINABLE.isInWorld(), "JOINABLE isInWorld");
        Assert.isFalse(NetworkStatus.ONLINE.isInWorld(), "ONLINE is not isInWorld");
        Assert.isFalse(NetworkStatus.OFFLINE.isInWorld(), "OFFLINE is not isInWorld");
    }
}
