package com.loontail.network.agent.minecraft;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.McVersion;

import java.io.BufferedReader;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parser and resolver for Mojang's official ProGuard mappings (the per-version
 * {@code client.txt}). Lets the rest of the agent reference Minecraft by stable,
 * readable Mojmap names (e.g. {@code net.minecraft.client.gui.GuiGraphics}); this
 * class translates those to the obfuscated runtime names of the installed
 * version. Nothing obfuscated is ever hard-coded — it all comes from the mapping
 * file, which is located next to the version jar or downloaded once and cached.
 *
 * <p>If the mappings cannot be obtained or parsed, callers fall back to a
 * logging-only UI (never a window) — see {@code LoontailNetworkAgent}.
 */
public final class Mappings {

    /** Per-class member tables (obf names keyed by Mojmap signature). */
    private static final class ClassEntry {
        final Map<String, String> methods = new HashMap<>();
        final Map<String, String> fields = new HashMap<>();
    }

    private final Map<String, String> classObf = new HashMap<>();
    private final Map<String, ClassEntry> members = new HashMap<>();

    /**
     * True for a deobfuscated runtime that already ships Mojmap names (Minecraft's
     * calendar releases, e.g. 26.x, no longer publish {@code client_mappings}). Every
     * name then resolves to itself — no translation table is needed.
     */
    private final boolean identity;

    private Mappings() {
        this.identity = false;
    }

    private Mappings(boolean identity) {
        this.identity = identity;
    }

    /** Identity mappings for a runtime that is already Mojmap-named (no obfuscation). */
    public static Mappings identity() {
        return new Mappings(true);
    }

    // --- Loading -----------------------------------------------------------

    /** The outcome of {@link #load}: why the mappings were/weren't obtained, plus the
     *  usable table ({@code null} in safe-mode). */
    public record Loaded(MappingSource source, Mappings mappings) {
        /** True when a usable table was produced (an obfuscated table or identity). */
        public boolean usable() {
            return mappings != null;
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
                Mappings mappings = new Mappings();
                mappings.parse(obfuscated.clientTxt(), keepMembersFor);
                AgentLog.VERSION.info("Loaded Minecraft mappings for " + version + " ("
                        + mappings.classObf.size() + " classes)");
                return new Loaded(source, mappings);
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
            return new Loaded(source, identity());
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
        String url;
        try {
            url = mappingsUrl(versionJson);
        } catch (Exception ex) {
            return new MappingSource.ParseFailed("unreadable " + version + ".json: " + ex);
        }
        if (url == null) {
            // <id>.json present but declares no client_mappings. Deobfuscated era => identity;
            // obfuscated era => the metadata is wrong/corrupt, never identity.
            return McVersion.parse(version).isDeobfuscatedRuntime()
                    ? new MappingSource.IdentityRuntime(version)
                    : new MappingSource.MissingMetadata(version + ".json has no client_mappings");
        }
        try {
            AgentLog.VERSION.info("Downloading Minecraft mappings for " + version + "...");
            download(url, cached);
        } catch (Exception ex) {
            return new MappingSource.DownloadFailed(ex.toString());
        }
        return Files.isRegularFile(cached)
                ? new MappingSource.Obfuscated(cached)
                : new MappingSource.DownloadFailed("download produced no file");
    }

    private static String mappingsUrl(Path versionJson) throws IOException {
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
        return mappings.has("url") ? mappings.get("url").getAsString() : null;
    }

    private static void download(String url, Path target) throws IOException, InterruptedException {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(15))
                .build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .build();
        Files.createDirectories(target.getParent());
        HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() != 200) {
            Files.deleteIfExists(target);
            throw new IOException("mappings download failed with HTTP " + response.statusCode());
        }
    }

    // --- Parsing -----------------------------------------------------------

    private void parse(Path file, Set<String> keepMembersFor) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            String line;
            ClassEntry current = null;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty() || line.charAt(0) == '#') {
                    continue;
                }
                if (line.charAt(0) != ' ' && line.charAt(0) != '\t') {
                    current = parseClassHeader(line, keepMembersFor);
                } else if (current != null) {
                    parseMember(line.trim(), current);
                }
            }
        }
    }

    /** Returns the member table to fill if this class is wanted, else null. */
    private ClassEntry parseClassHeader(String line, Set<String> keepMembersFor) {
        int arrow = line.indexOf(" -> ");
        if (arrow < 0 || !line.endsWith(":")) {
            return null;
        }
        String moj = line.substring(0, arrow);
        String obf = line.substring(arrow + 4, line.length() - 1);
        classObf.put(moj, obf);
        if (keepMembersFor.contains(moj)) {
            ClassEntry entry = new ClassEntry();
            members.put(moj, entry);
            return entry;
        }
        return null;
    }

    private void parseMember(String line, ClassEntry entry) {
        int arrow = line.lastIndexOf(" -> ");
        if (arrow < 0) {
            return;
        }
        String obf = line.substring(arrow + 4);
        String decl = line.substring(0, arrow);
        // Strip the optional "start:end:" line-number prefix.
        int colon = decl.indexOf(':');
        if (colon >= 0) {
            int second = decl.indexOf(':', colon + 1);
            if (second >= 0) {
                decl = decl.substring(second + 1);
            }
        }
        int paren = decl.indexOf('(');
        if (paren < 0) {
            // Field: "<type> <name>"
            int space = decl.lastIndexOf(' ');
            if (space > 0) {
                entry.fields.put(decl.substring(space + 1), obf);
            }
        } else {
            // Method: "<rettype> <name>(<params>)"
            int nameStart = decl.lastIndexOf(' ', paren);
            String name = decl.substring(nameStart + 1, paren);
            String params = decl.substring(paren + 1, decl.indexOf(')'));
            entry.methods.put(name + "(" + params + ")", obf);
        }
    }

    // --- Resolution --------------------------------------------------------

    public String obfClass(String mojClass) {
        if (identity) {
            return mojClass;
        }
        String obf = classObf.get(mojClass);
        if (obf == null) {
            throw new IllegalStateException("unmapped class: " + mojClass);
        }
        return obf;
    }

    /** @param signature e.g. {@code "fill(int,int,int,int,int)"} (Mojmap types) */
    public String obfMethod(String mojClass, String signature) {
        if (identity) {
            return methodName(signature);
        }
        ClassEntry entry = members.get(mojClass);
        String obf = entry == null ? null : entry.methods.get(signature);
        if (obf == null) {
            throw new IllegalStateException("unmapped method: " + mojClass + "#" + signature);
        }
        return obf;
    }

    public String obfField(String mojClass, String fieldName) {
        if (identity) {
            return fieldName;
        }
        ClassEntry entry = members.get(mojClass);
        String obf = entry == null ? null : entry.fields.get(fieldName);
        if (obf == null) {
            throw new IllegalStateException("unmapped field: " + mojClass + "#" + fieldName);
        }
        return obf;
    }

    /** The bare method name from a {@code "name(params)"} Mojmap signature. */
    private static String methodName(String signature) {
        int paren = signature.indexOf('(');
        return paren < 0 ? signature : signature.substring(0, paren);
    }
}
