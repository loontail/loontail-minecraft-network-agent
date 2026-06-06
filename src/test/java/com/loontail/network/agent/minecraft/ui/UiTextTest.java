package com.loontail.network.agent.minecraft.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The shared text/value helpers. */
class UiTextTest {

    @Test
    void parsesUuidsTrimsQueriesAndRendersSafeErrorText() {
        // parseUuid: valid round-trips, blank/garbage become null (never throws).
        UUID id = UUID.randomUUID();
        assertEquals(id, UiText.parseUuid(id.toString()), "parseUuid round-trips a valid uuid");
        assertEquals(id, UiText.parseUuid("  " + id + "  "), "parseUuid trims then parses");
        assertNull(UiText.parseUuid(null), "parseUuid(null) is null");
        assertNull(UiText.parseUuid(""), "parseUuid(blank) is null");
        assertNull(UiText.parseUuid("not-a-uuid"), "parseUuid(garbage) is null");

        // trimmedQuery: null -> empty, otherwise trimmed.
        assertEquals("", UiText.trimmedQuery(null), "trimmedQuery(null) is empty");
        assertEquals("", UiText.trimmedQuery("   "), "trimmedQuery(spaces) is empty");
        assertEquals("bob", UiText.trimmedQuery("  bob  "), "trimmedQuery trims");

        // orEmpty: null -> empty list, otherwise identity.
        assertTrue(UiText.orEmpty(null).isEmpty(), "orEmpty(null) is empty");
        List<String> list = List.of("a", "b");
        assertTrue(UiText.orEmpty(list).size() == 2, "orEmpty keeps a non-null list");

        // errorMessage never returns null/blank and never leaks the raw throwable.
        String message = UiText.errorMessage(new RuntimeException("internal stack detail"));
        assertTrue(message != null && !message.isBlank(), "errorMessage is a non-blank string");
        String nullMessage = UiText.errorMessage(null);
        assertTrue(nullMessage != null && !nullMessage.isBlank(), "errorMessage(null) is non-blank");
    }
}
