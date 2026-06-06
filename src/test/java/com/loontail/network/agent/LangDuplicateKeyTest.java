package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Each lang file must declare every top-level key at most once. Parsed via Gson, a duplicate
 * key is silently last-wins (its {@code keySet()} hides it) — which is exactly how
 * {@code loontail.network.action.remove} ended up defined twice. So this scans line-by-line,
 * not through Gson, to catch a re-introduced duplicate.
 */
class LangDuplicateKeyTest {

    private static final Pattern KEY = Pattern.compile("^\\s*\"([^\"]+)\"\\s*:");

    @Test
    void eachLangFileDeclaresEveryKeyAtMostOnce() throws Exception {
        for (String code : new String[] {"en_us", "ru_ru"}) {
            assertNoDuplicateKeys(code);
        }
    }

    private static void assertNoDuplicateKeys(String code) throws Exception {
        String path = "/loontail/network/lang/" + code + ".json";
        Set<String> seen = new HashSet<>();
        try (InputStream in = LangDuplicateKeyTest.class.getResourceAsStream(path)) {
            assertNotNull(in, path + " is on the classpath");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = KEY.matcher(line);
                if (matcher.find()) {
                    assertTrue(seen.add(matcher.group(1)),
                            code + ".json has a duplicate key: " + matcher.group(1));
                }
            }
        }
    }
}
