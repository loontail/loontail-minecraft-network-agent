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
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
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
        if (!isHttps(manifest.url())) {
            // The mappings drive every reflective bind and ASM hook: never fetch the trust root
            // over cleartext. Reject before any request is even attempted.
            return new MappingSource.DownloadFailed("non-https mappings url rejected: " + manifest.url());
        }
        try {
            AgentLog.VERSION.info("Downloading Minecraft mappings for " + version + "...");
            download(downloadClient(), manifest, cached);
        } catch (Exception ex) {
            return new MappingSource.DownloadFailed(ex.toString());
        }
        return Files.isRegularFile(cached)
                ? new MappingSource.Obfuscated(cached)
                : new MappingSource.DownloadFailed("download produced no file");
    }

    private static boolean isHttps(String url) {
        return url != null && url.toLowerCase(Locale.ROOT).startsWith("https://");
    }

    /**
     * The {@code downloads.client_mappings} entry from the version JSON. {@code sha1} and
     * {@code size} are the integrity controls Mojang's manifest always carries; either may be
     * {@code null}/{@code -1} on a malformed manifest, in which case that check is skipped.
     */
    record Manifest(String url, String sha1, long size) {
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
        String sha1 = mappings.has("sha1") ? mappings.get("sha1").getAsString() : null;
        long size = mappings.has("size") ? mappings.get("size").getAsLong() : -1L;
        return new Manifest(mappings.get("url").getAsString(), sha1, size);
    }

    /**
     * The {@link HttpClient} the mappings download uses. {@link HttpClient.Redirect#NORMAL}
     * follows a CDN 3xx but refuses an HTTPS&rarr;HTTP downgrade, so a redirect cannot drop the
     * trust root onto cleartext.
     */
    static HttpClient downloadClient() {
        return HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    /**
     * Download the mappings to a sibling temp file, verify the HTTP status, byte count, and
     * SHA-1 against the manifest, then atomically move the verified file onto {@code target}.
     * The temp file is deleted on any failure (status, size, or digest mismatch), so a partial
     * or tampered download can never poison the cache: {@code target} is only ever written by a
     * single atomic move of an already-verified file.
     */
    static void download(HttpClient client, Manifest manifest, Path target)
            throws IOException, InterruptedException {
        Files.createDirectories(target.getParent());
        Path tmp = Files.createTempFile(target.getParent(), "client", ".txt.part");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(manifest.url()))
                    .timeout(Duration.ofSeconds(60))
                    .build();
            HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(tmp));
            if (response.statusCode() != 200) {
                throw new IOException("mappings download failed with HTTP " + response.statusCode());
            }
            verify(tmp, manifest);
            Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | InterruptedException | RuntimeException failure) {
            Files.deleteIfExists(tmp);
            throw failure;
        }
    }

    private static void verify(Path file, Manifest manifest) throws IOException {
        long actualSize = Files.size(file);
        if (manifest.size() >= 0 && actualSize != manifest.size()) {
            throw new IOException("mappings size mismatch: expected " + manifest.size()
                    + " but got " + actualSize);
        }
        if (manifest.sha1() != null) {
            String actualSha1 = sha1(file);
            if (!actualSha1.equalsIgnoreCase(manifest.sha1())) {
                throw new IOException("mappings SHA-1 mismatch: expected " + manifest.sha1()
                        + " but got " + actualSha1);
            }
        }
    }

    private static String sha1(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(Files.readAllBytes(file));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            // why: SHA-1 is a guaranteed MessageDigest algorithm on every JDK.
            throw new IOException("SHA-1 unavailable", impossible);
        }
    }
}
