package com.loontail.network.agent;

import com.loontail.network.agent.test.Assert;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Each lang file must declare every top-level key at most once. Parsed via Gson, a duplicate
 * key is silently last-wins (its {@code keySet()} hides it) — which is exactly how
 * {@code loontail.network.action.remove} ended up defined twice. So this scans line-by-line,
 * not through Gson, to catch a re-introduced duplicate.
 */
public final class LangDuplicateKeyTest {

    private static final Pattern KEY = Pattern.compile("^\\s*\"([^\"]+)\"\\s*:");

    public static void run() throws Exception {
        for (String code : new String[] {"en_us", "ru_ru"}) {
            assertNoDuplicateKeys(code);
        }
    }

    private static void assertNoDuplicateKeys(String code) throws Exception {
        String path = "/loontail/network/lang/" + code + ".json";
        Set<String> seen = new HashSet<>();
        try (InputStream in = LangDuplicateKeyTest.class.getResourceAsStream(path)) {
            Assert.notNull(in, path + " is on the classpath");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = KEY.matcher(line);
                if (matcher.find()) {
                    Assert.isTrue(seen.add(matcher.group(1)),
                            code + ".json has a duplicate key: " + matcher.group(1));
                }
            }
        }
    }
}
