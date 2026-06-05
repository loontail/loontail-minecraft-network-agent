package com.loontail.network.agent;

import com.google.gson.Gson;
import com.google.gson.JsonObject;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Localized strings for toasts and UI labels, ported from the mod's language
 * files. Loads {@code en_us} as the base and overlays the user's language when
 * available (currently {@code ru_ru}). Keys mirror the mod's translation keys,
 * with {@code %s} placeholders formatted via {@link String#format}.
 */
public final class Lang {

    private static final Map<String, String> STRINGS = new HashMap<>();

    static {
        load("en_us");
        // Overlay a translated file when one ships for the user's language.
        if ("ru".equals(languageOverride())) {
            load("ru_ru");
        }
    }

    private Lang() {
    }

    private static String languageOverride() {
        String forced = System.getProperty("loontail.network.lang");
        if (forced != null && !forced.isBlank()) {
            return forced.trim().toLowerCase(Locale.ROOT);
        }
        return Locale.getDefault().getLanguage();
    }

    private static void load(String code) {
        String path = "/loontail/network/lang/" + code + ".json";
        try (InputStream in = Lang.class.getResourceAsStream(path)) {
            if (in == null) {
                return;
            }
            JsonObject json = new Gson().fromJson(
                    new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class);
            if (json != null) {
                for (String key : json.keySet()) {
                    STRINGS.put(key, json.get(key).getAsString());
                }
            }
        } catch (Exception ex) {
            AgentLog.AGENT.debug("could not load language " + code + ": " + ex);
        }
    }

    /** Translate a key, falling back to the key itself when unknown. */
    public static String t(String key) {
        return STRINGS.getOrDefault(key, key);
    }

    /** Translate and format a key with {@code %s}-style arguments. */
    public static String t(String key, Object... args) {
        String template = STRINGS.getOrDefault(key, key);
        if (args == null || args.length == 0) {
            return template;
        }
        try {
            return String.format(template, args);
        } catch (RuntimeException ex) {
            return template;
        }
    }
}
