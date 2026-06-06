package com.loontail.network.agent;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.core.model.MinecraftSessionData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The launch session read ONCE at startup and threaded from UI setup through to bootstrap, so
 * {@code sun.java.command} is tokenised a single time instead of on every bootstrap backoff
 * (audit agent-config). A thin holder over {@link LaunchSession.Result}, plus the resolved base
 * Minecraft version: a modded launch reports the loader's profile id as {@code --version}
 * (e.g. {@code fabric-loader-0.19.3-1.21.4} or {@code 1.21.4-forge-54.1.0}), so it is normalized to
 * the real game version via the profile json's {@code inheritsFrom} — otherwise version reporting,
 * mapping lookup and the compatibility gate would all key off the profile id, not {@code 1.21.4}.
 */
record LaunchContext(LaunchSession.Result launch, String minecraftVersion) {

    static LaunchContext read() {
        LaunchSession.Result launch = LaunchSession.read();
        return new LaunchContext(launch, resolveMcVersion(launch.minecraftVersion(), launch.gameDir()));
    }

    boolean hasIdentity() {
        return launch.hasIdentity();
    }

    MinecraftSessionData session() {
        return launch.session();
    }

    String gameDir() {
        return launch.gameDir();
    }

    /**
     * The base Minecraft version for a launched {@code --version}: when {@code <gameDir>/versions/
     * <version>/<version>.json} declares {@code inheritsFrom} (every Fabric/Forge/NeoForge/Quilt
     * profile does), return that; otherwise the raw version. Any missing/unreadable metadata keeps
     * the raw version, which the version-profile + mapping layers already degrade on safely.
     */
    static String resolveMcVersion(String rawVersion, String gameDir) {
        if (rawVersion == null || gameDir == null) {
            return rawVersion;
        }
        try {
            Path json = Path.of(gameDir, "versions", rawVersion, rawVersion + ".json");
            if (!Files.isRegularFile(json)) {
                return rawVersion;
            }
            JsonObject root = new Gson().fromJson(Files.readString(json, StandardCharsets.UTF_8),
                    JsonObject.class);
            if (root != null && root.has("inheritsFrom")) {
                String inherits = root.get("inheritsFrom").getAsString();
                if (inherits != null && !inherits.isBlank()) {
                    return inherits.trim();
                }
            }
        } catch (Exception ignored) {
            // Unreadable/odd profile metadata → keep the raw version (safe-mode handles it).
        }
        return rawVersion;
    }
}
