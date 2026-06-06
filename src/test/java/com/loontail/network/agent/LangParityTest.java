package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.core.model.NetworkStatus;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/**
 * Language parity: {@code en_us} and {@code ru_ru} must define the same key set, each shared
 * key must carry the same number of {@code %s}/{@code %d} placeholders (or a format call
 * crashes at runtime), and every {@link NetworkStatus} translation key must exist in both.
 * Parity is otherwise enforced only by a doc rule and a coincidental equal count.
 */
class LangParityTest {

    @Test
    void enAndRuShareKeysAndPlaceholderCounts() throws Exception {
        Map<String, String> en = load("en_us");
        Map<String, String> ru = load("ru_ru");
        assertTrue(!en.isEmpty(), "en_us loaded");
        assertTrue(!ru.isEmpty(), "ru_ru loaded");

        for (String key : en.keySet()) {
            assertTrue(ru.containsKey(key), "ru_ru is missing key present in en_us: " + key);
        }
        for (String key : ru.keySet()) {
            assertTrue(en.containsKey(key), "en_us is missing key present in ru_ru: " + key);
        }
        for (String key : en.keySet()) {
            assertEquals(placeholders(en.get(key)), placeholders(ru.get(key)),
                    "placeholder count matches for key " + key);
        }
        for (NetworkStatus status : NetworkStatus.values()) {
            assertTrue(en.containsKey(status.translationKey()),
                    "en_us has status key " + status.translationKey());
            assertTrue(ru.containsKey(status.translationKey()),
                    "ru_ru has status key " + status.translationKey());
        }
    }

    private static int placeholders(String text) {
        int count = 0;
        for (int i = 0; i + 1 < text.length(); i++) {
            if (text.charAt(i) == '%') {
                char next = text.charAt(i + 1);
                if (next == '%') {
                    i++;
                } else if (next == 's' || next == 'd') {
                    count++;
                }
            }
        }
        return count;
    }

    private static Map<String, String> load(String code) throws Exception {
        String path = "/loontail/network/lang/" + code + ".json";
        try (InputStream in = LangParityTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path + " is on the classpath");
            JsonObject json = new Gson().fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            Map<String, String> out = new TreeMap<>();
            for (String key : json.keySet()) {
                out.put(key, json.get(key).getAsString());
            }
            return out;
        }
    }
}
