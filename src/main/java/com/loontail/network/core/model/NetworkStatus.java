package com.loontail.network.core.model;

/**
 * The four user statuses understood by the network service. Wire values are
 * the camelCase strings {@code offline}, {@code online}, {@code inWorld},
 * {@code joinable}.
 */
public enum NetworkStatus {
    OFFLINE("offline"),
    ONLINE("online"),
    IN_WORLD("inWorld"),
    JOINABLE("joinable");

    private final String wireValue;

    NetworkStatus(String wireValue) {
        this.wireValue = wireValue;
    }

    public String wireValue() {
        return wireValue;
    }

    /** The translation key suffix used for localized labels. */
    public String translationKey() {
        return "loontail.network.status." + wireValue;
    }

    public boolean isInWorld() {
        return this == IN_WORLD || this == JOINABLE;
    }

    public static NetworkStatus fromWire(String value) {
        if (value == null) {
            return OFFLINE;
        }
        return switch (value) {
            case "online" -> ONLINE;
            case "inWorld" -> IN_WORLD;
            case "joinable" -> JOINABLE;
            default -> OFFLINE;
        };
    }
}
