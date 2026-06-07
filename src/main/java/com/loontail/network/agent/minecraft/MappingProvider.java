package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.IntermediaryNamespace;
import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.core.model.Loader;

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
 *
 * <p><strong>Premain is non-blocking (ADR-0013).</strong> The agent's premain thread
 * must never wait on an unbounded mappings download (audit agent-runtime#19), so it
 * calls {@link #loadCached} — which only ever reads an already-cached {@code client.txt}
 * or builds the {@link MappingSource.IdentityRuntime IdentityRuntime} table, never the
 * network — and, on a cold cache, kicks {@link #prefetch} on a background daemon thread
 * to fill the cache for the next launch. The integrity-checked download itself (SHA-1 +
 * size verification, atomic write, HTTPS-only, redirect following — W4-T10) is shared by
 * {@link #load} and {@link #prefetch}; only {@code loadCached} omits it.
 */
public final class MappingProvider {

    private MappingProvider() {
    }

    /** The outcome of {@link #load}: why the mappings were/weren't obtained, plus the
     *  usable table ({@code null} in safe-mode). */
    public record Loaded(MappingSource source, LoaderNaming table) {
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
     * <p>This is the download-capable path: on a cold cache it performs the synchronous
     * integrity-checked download. It must NOT run on the premain thread — see
     * {@link #loadCached} for the non-blocking startup path (ADR-0013).
     *
     * @param keepMembersFor only parse member tables for these Mojmap classes
     *                       (class headers for every class are always recorded)
     */
    public static Loaded load(Path gameDir, String version, Set<String> keepMembersFor) {
        return classify(resolve(gameDir, version), version, keepMembersFor, Loader.VANILLA);
    }

    /**
     * The cache-only startup path (ADR-0013): resolve and parse the mappings using ONLY an
     * already-cached {@code client.txt} or the {@link MappingSource.IdentityRuntime} table —
     * never the network. On a cold cache that would otherwise be filled by a download, this
     * returns a {@code null}-table {@link Loaded} (safe-mode) so the premain thread registers
     * nothing this run; the caller then kicks {@link #prefetch} for the next launch.
     *
     * <p>The warm-cache and identity-runtime outcomes are byte-for-byte identical to
     * {@link #load} — the only divergence is that {@code loadCached} never downloads.
     */
    public static Loaded loadCached(Path gameDir, String version, Set<String> keepMembersFor) {
        return loadCached(gameDir, version, keepMembersFor, Loader.VANILLA);
    }

    /**
     * The cache-only startup path for a specific mod loader. The loader decides the runtime naming
     * namespace: NeoForge (and the 26.x deobfuscated era) run Mojmap, so they resolve to the identity
     * table with no {@code client.txt}; vanilla uses the obfuscated table parsed from {@code client.txt}.
     */
    public static Loaded loadCached(Path gameDir, String version, Set<String> keepMembersFor,
                                    Loader loader) {
        return classify(resolveCached(gameDir, version, loader), version, keepMembersFor, loader);
    }

    /**
     * Fill the mappings cache for the next launch on a background daemon thread, best-effort:
     * runs the same integrity-checked download {@link #load} would, then returns. Any failure
     * (no metadata, non-HTTPS, network, SHA-1 mismatch) is logged and swallowed — this never
     * throws and never blocks the caller. A no-op when there is nothing to fetch (warm cache,
     * identity runtime, or missing/cleartext metadata).
     */
    public static void prefetch(Path gameDir, String version, Set<String> keepMembersFor) {
        Thread thread = new Thread(() -> prefetchNow(gameDir, version, keepMembersFor),
                "loontail-mappings-prefetch");
        thread.setDaemon(true);
        thread.start();
    }

    private static void prefetchNow(Path gameDir, String version, Set<String> keepMembersFor) {
        try {
            Resolution resolution = resolve(gameDir, version);
            if (resolution instanceof Resolution.Done(MappingSource source)
                    && source instanceof MappingSource.Obfuscated) {
                AgentLog.VERSION.info("Prefetched Minecraft mappings for " + version
                        + " - the in-game UI will be available next launch");
            } else {
                MappingSource source = terminalSource(resolution, version);
                if (!source.usable()) {
                    AgentLog.VERSION.debug("Mappings prefetch for " + version
                            + " had nothing to fetch [" + source.describe() + "]");
                }
            }
        } catch (Throwable failure) {
            AgentLog.VERSION.warn("Mappings prefetch for " + version + " failed", failure);
        }
    }

    /**
     * Turn a resolved {@link MappingSource} into a {@link Loaded}: an {@link MappingSource.Obfuscated}
     * source is parsed into an obfuscated table, {@link MappingSource.IdentityRuntime} builds the
     * identity table, and every failure variant yields a {@code null} table (safe-mode). Shared by
     * {@link #load} and {@link #loadCached} so both classify an obtained source identically.
     */
    private static Loaded classify(Resolution resolution, String version, Set<String> keepMembersFor,
                                   Loader loader) {
        MappingSource source = terminalSource(resolution, version);
        if (source instanceof MappingSource.Obfuscated obfuscated) {
            try {
                MappingTable table = MappingTable.parse(obfuscated.clientTxt(), keepMembersFor);
                LoaderNaming naming = forLoader(table, loader);
                AgentLog.VERSION.info("Loaded Minecraft mappings for " + version + " ("
                        + table.classCount() + " classes, " + loader.displayName() + " naming)");
                return new Loaded(source, naming);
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

    /**
     * Pick the runtime naming for an obfuscated table. Fabric/Quilt run intermediary names, so the table
     * is wrapped in the {@link IntermediaryNamespace} (Mojmap &rarr; official &rarr; intermediary, the
     * official leg being this very table); vanilla uses the obfuscated table directly. NeoForge and Forge
     * never reach here — both resolve to {@link MappingSource.IdentityRuntime} (Mojmap-official runtime)
     * before the client.txt check.
     */
    private static LoaderNaming forLoader(MappingTable table, Loader loader) {
        return switch (loader) {
            case FABRIC, QUILT -> IntermediaryNamespace.forFabric(table);
            default -> table;
        };
    }

    /**
     * The classification of a game-dir + version <em>before</em> deciding whether to download:
     * either a {@link Done terminal source} (cache hit, identity runtime, or a failure) or a
     * {@link Pending download intent} (cold cache with a valid HTTPS manifest). The download path
     * acts on {@code Pending}; the cache-only path rejects it.
     */
    private sealed interface Resolution {
        /** A terminal source — no download is needed or possible. */
        record Done(MappingSource source) implements Resolution {
        }

        /** A cold cache that a verified download would fill, with the manifest + cache target. */
        record Pending(Manifest manifest, Path cached) implements Resolution {
        }
    }

    /** Resolve and, on a {@link Resolution.Pending} cold cache, perform the integrity-checked download. */
    private static Resolution resolve(Path gameDir, String version) {
        Resolution resolution = classifyCache(gameDir, version, Loader.VANILLA);
        if (resolution instanceof Resolution.Pending(Manifest manifest, Path cached)) {
            try {
                AgentLog.VERSION.info("Downloading Minecraft mappings for " + version + "...");
                download(downloadClient(), manifest, cached);
            } catch (Exception ex) {
                return new Resolution.Done(new MappingSource.DownloadFailed(ex.toString()));
            }
            return new Resolution.Done(Files.isRegularFile(cached)
                    ? new MappingSource.Obfuscated(cached)
                    : new MappingSource.DownloadFailed("download produced no file"));
        }
        return resolution;
    }

    /** Resolve using only the on-disk cache/metadata: a cold-cache {@link Resolution.Pending} never downloads. */
    private static Resolution resolveCached(Path gameDir, String version, Loader loader) {
        Resolution resolution = classifyCache(gameDir, version, loader);
        if (resolution instanceof Resolution.Pending) {
            return new Resolution.Done(new MappingSource.DownloadFailed(
                    "mappings not cached for " + version + " - prefetching for next launch"));
        }
        return resolution;
    }

    /** A {@link Resolution.Pending} resolved to a terminal source means the download never ran (cache-only). */
    private static MappingSource terminalSource(Resolution resolution, String version) {
        return resolution instanceof Resolution.Done(MappingSource source)
                ? source
                : new MappingSource.DownloadFailed("mappings not cached for " + version);
    }

    /**
     * Classify the game dir + version from the on-disk cache/metadata alone (no network): a cached
     * {@code client.txt} is {@link MappingSource.Obfuscated}; the deobfuscated era is
     * {@link MappingSource.IdentityRuntime}; a valid HTTPS manifest with no cache yet is a
     * {@link Resolution.Pending} download intent; everything else is a terminal failure.
     */
    private static Resolution classifyCache(Path gameDir, String version, Loader loader) {
        if (gameDir == null || version == null) {
            return done(new MappingSource.MissingMetadata("no gameDir/version"));
        }
        // NeoForge and modern (1.20.2+) Forge both run a deobfuscated MOJANG-OFFICIAL (Mojmap) runtime:
        // classes AND members carry their official names (the SRG/mcp_config layer is build-time only,
        // remapped to official before launch). Both therefore resolve to the identity namespace and need
        // no client.txt — independent of the version's obfuscation era. The agent's supported floor is
        // 1.20.2, after Forge's move to official-at-runtime, so no Mixed-SRG namespace is needed.
        if (loader == Loader.NEOFORGE || loader == Loader.FORGE) {
            return done(new MappingSource.IdentityRuntime(version));
        }
        Path versionDir = gameDir.resolve("versions").resolve(version);
        Path cached = versionDir.resolve("client.txt");
        if (Files.isRegularFile(cached)) {
            return done(new MappingSource.Obfuscated(cached));
        }
        Path versionJson = versionDir.resolve(version + ".json");
        if (!Files.isRegularFile(versionJson)) {
            // No client.txt and no version metadata. Identity is legitimate only for the
            // deobfuscated era (>= 26.1); on an obfuscated version this is a hard error.
            return done(McVersion.parse(version).isDeobfuscatedRuntime()
                    ? new MappingSource.IdentityRuntime(version)
                    : new MappingSource.MissingMetadata("no client.txt and no " + version + ".json"));
        }
        Manifest manifest;
        try {
            manifest = readManifest(versionJson);
        } catch (Exception ex) {
            return done(new MappingSource.ParseFailed("unreadable " + version + ".json: " + ex));
        }
        if (manifest == null) {
            // <id>.json present but declares no client_mappings. Deobfuscated era => identity;
            // obfuscated era => the metadata is wrong/corrupt, never identity.
            return done(McVersion.parse(version).isDeobfuscatedRuntime()
                    ? new MappingSource.IdentityRuntime(version)
                    : new MappingSource.MissingMetadata(version + ".json has no client_mappings"));
        }
        if (!isHttps(manifest.url())) {
            // The mappings drive every reflective bind and ASM hook: never fetch the trust root
            // over cleartext. Reject before any request is even attempted.
            return done(new MappingSource.DownloadFailed("non-https mappings url rejected: " + manifest.url()));
        }
        return new Resolution.Pending(manifest, cached);
    }

    private static Resolution done(MappingSource source) {
        return new Resolution.Done(source);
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
