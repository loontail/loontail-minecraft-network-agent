package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;
import com.loontail.network.core.api.ApiException;

import java.util.List;
import java.util.UUID;

/** Small text/value helpers shared across the in-game UI. */
final class UiText {

    private UiText() {
    }

    /** Parse a UUID string, returning {@code null} if it is blank or malformed. */
    static UUID parseUuid(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(value.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** A user-facing message for a failed async call (never exposes internals). */
    static String errorMessage(Throwable error) {
        Throwable cause = (error != null && error.getCause() != null) ? error.getCause() : error;
        if (cause instanceof ApiException api && !api.isServiceUnavailable()) {
            String message = api.getMessage();
            if (message != null && !message.isBlank()) {
                return message;
            }
        }
        return Lang.t("loontail.network.error.unavailable");
    }

    /** The trimmed search query, or empty when unset. */
    static String trimmedQuery(String query) {
        return query == null ? "" : query.trim();
    }

    static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }
}
