package com.loontail.network.agent.minecraft;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.McVersion;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Set;

/**
 * Acquires Minecraft's official ProGuard mappings (the per-version {@code client.txt})
 * for a game directory and classifies the outcome as a typed {@link MappingSource}.
 * The mapping file is located next to the version jar or downloaded once and cached.
 *
 * <p>This is the IO/integrity half of the old {@code Mappings}: the pure
 * name-translation table lives in {@link MappingTable}. If the mappings cannot be
 * obtained or parsed, callers fall back to a logging-only UI (never a window) — see
 * {@code LoontailNetworkAgent}.
 */
public final class MappingProvider {

    private MappingProvider() {
    }

    /** The outcome of {@link #load}: why the mappings were/weren't obtained, plus the
     *  usable table ({@code null} in safe-mode). */
    public record Loaded(MappingSource source, MappingTable table) {
        /** True when a usable table was produced (an obfuscated table or identity). */
        public boolean usable() {
            return table != null;
        }
    }

    /**
     * Locate (or download) and parse the client mappings for the given game
     * directory + version, classifying the outcome as a typed {@link MappingSource}.
     * Only {@link MappingSource.Obfuscated}/{@link MappingSource.IdentityRuntime}
     * yield a usable table; a missing-metadata/download/parse failure returns a
     * {@code null} table so the caller drops to safe-mode (never identity).
     *
     * @param keepMembersFor only parse member tables for these Mojmap classes
     *                       (class headers for every class are always recorded)
     */
    public static Loaded load(Path gameDir, String version, Set<String> keepMembersFor) {
        MappingSource source = resolveSource(gameDir, version);
        if (source instanceof MappingSource.Obfuscated obfuscated) {
            try {
                MappingTable table = MappingTable.parse(obfuscated.clientTxt(), keepMembersFor);
                AgentLog.VERSION.info("Loaded Minecraft mappings for " + version + " ("
                        + table.classCount() + " classes)");
                return new Loaded(source, table);
            } catch (Exception ex) {
                MappingSource failed = new MappingSource.ParseFailed(ex.toString());
                AgentLog.VERSION.warn("Could not parse Minecraft mappings for " + version
                        + " - in-game UI disabled [" + failed.describe() + "]", ex);
                return new Loaded(failed, null);
            }
        }
        if (source instanceof MappingSource.IdentityRuntime) {
            AgentLog.VERSION.info("No official mappings for " + version
                    + " - assuming a deobfuscated (Mojmap-named) runtime");
            return new Loaded(source, MappingTable.identity());
        }
        AgentLog.VERSION.warn("No usable Minecraft mappings for " + version
                + " - in-game UI disabled [" + source.describe() + "]");
        return new Loaded(source, null);
    }

    private static MappingSource resolveSource(Path gameDir, String version) {
        if (gameDir == null || version == null) {
            return new MappingSource.MissingMetadata("no gameDir/version");
        }
        Path versionDir = gameDir.resolve("versions").resolve(version);
        Path cached = versionDir.resolve("client.txt");
        if (Files.isRegularFile(cached)) {
            return new MappingSource.Obfuscated(cached);
        }
        Path versionJson = versionDir.resolve(version + ".json");
        if (!Files.isRegularFile(versionJson)) {
            // No client.txt and no version metadata. Identity is legitimate only for the
            // deobfuscated era (>= 26.1); on an obfuscated version this is a hard error.
            return McVersion.parse(version).isDeobfuscatedRuntime()
                    ? new MappingSource.IdentityRuntime(version)
                    : new MappingSource.MissingMetadata("no client.txt and no " + version + ".json");
        }
        Manifest manifest;
        try {
            manifest = readManifest(versionJson);
        } catch (Exception ex) {
            return new MappingSource.ParseFailed("unreadable " + version + ".json: " + ex);
        }
        if (manifest == null) {
            // <id>.json present but declares no client_mappings. Deobfuscated era => identity;
            // obfuscated era => the metadata is wrong/corrupt, never identity.
            return McVersion.parse(version).isDeobfuscatedRuntime()
                    ? new MappingSource.IdentityRuntime(version)
                    : new MappingSource.MissingMetadata(version + ".json has no client_mappings");
        }
        try {
            AgentLog.VERSION.info("Downloading Minecraft mappings for " + version + "...");
            download(manifest, cached);
        } catch (Exception ex) {
            return new MappingSource.DownloadFailed(ex.toString());
        }
        return Files.isRegularFile(cached)
                ? new MappingSource.Obfuscated(cached)
                : new MappingSource.DownloadFailed("download produced no file");
    }

    /** The {@code downloads.client_mappings} entry from the version JSON. */
    private record Manifest(String url) {
    }

    private static Manifest readManifest(Path versionJson) throws IOException {
        String json = Files.readString(versionJson, StandardCharsets.UTF_8);
        JsonObject root = new Gson().fromJson(json, JsonObject.class);
        if (root == null || !root.has("downloads")) {
            return null;
        }
        JsonObject downloads = root.getAsJsonObject("downloads");
        if (!downloads.has("client_mappings")) {
            return null;
        }
        JsonObject mappings = downloads.getAsJsonObject("client_mappings");
        if (!mappings.has("url")) {
            return null;
        }
        return new Manifest(mappings.get("url").getAsString());
    }

    private static void download(Manifest manifest, Path target) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(manifest.url()))
                .timeout(Duration.ofSeconds(60))
                .build();
        Files.createDirectories(target.getParent());
        HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() != 200) {
            Files.deleteIfExists(target);
            throw new IOException("mappings download failed with HTTP " + response.statusCode());
        }
    }
}
