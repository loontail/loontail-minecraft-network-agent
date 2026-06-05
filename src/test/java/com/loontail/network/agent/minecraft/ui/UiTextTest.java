package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.test.Assert;

import java.util.List;
import java.util.UUID;

/** The shared text/value helpers. */
public final class UiTextTest {

    public static void run() {
        // parseUuid: valid round-trips, blank/garbage become null (never throws).
        UUID id = UUID.randomUUID();
        Assert.equals(id, UiText.parseUuid(id.toString()), "parseUuid round-trips a valid uuid");
        Assert.equals(id, UiText.parseUuid("  " + id + "  "), "parseUuid trims then parses");
        Assert.isNull(UiText.parseUuid(null), "parseUuid(null) is null");
        Assert.isNull(UiText.parseUuid(""), "parseUuid(blank) is null");
        Assert.isNull(UiText.parseUuid("not-a-uuid"), "parseUuid(garbage) is null");

        // trimmedQuery: null -> empty, otherwise trimmed.
        Assert.equals("", UiText.trimmedQuery(null), "trimmedQuery(null) is empty");
        Assert.equals("", UiText.trimmedQuery("   "), "trimmedQuery(spaces) is empty");
        Assert.equals("bob", UiText.trimmedQuery("  bob  "), "trimmedQuery trims");

        // orEmpty: null -> empty list, otherwise identity.
        Assert.isTrue(UiText.orEmpty(null).isEmpty(), "orEmpty(null) is empty");
        List<String> list = List.of("a", "b");
        Assert.isTrue(UiText.orEmpty(list).size() == 2, "orEmpty keeps a non-null list");

        // errorMessage never returns null/blank and never leaks the raw throwable.
        String message = UiText.errorMessage(new RuntimeException("internal stack detail"));
        Assert.isTrue(message != null && !message.isBlank(), "errorMessage is a non-blank string");
        String nullMessage = UiText.errorMessage(null);
        Assert.isTrue(nullMessage != null && !nullMessage.isBlank(), "errorMessage(null) is non-blank");
    }
}
