package com.loontail.network.agent.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.agent.minecraft.version.loader.IntermediaryNamespace;
import com.loontail.network.core.model.Loader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Drives every branch of {@link Mappings#load} with synthetic temp-dir fixtures
 * (fully offline — no network, never SKIP). Pins the G2 fix: "mappings unavailable"
 * (missing metadata / download / parse failure) must NOT be reported as a
 * deobfuscated identity runtime, and identity is chosen only for the >= 26.1 era.
 */
class MappingsLoadStatesTest {

    private static final Set<String> KEEP = Set.of("net.minecraft.client.Foo");

    @Test
    void loadClassifiesEveryMappingState() throws IOException {
        Path root = Files.createTempDirectory("loontail-mappings-states");
        try {
            obfuscatedClientTxtIsUsable(root);
            calendarNoClientMappingsIsIdentity(root);
            calendarWithoutMetadataIsIdentity(root);
            obfuscatedWithoutMetadataIsNotIdentity(root);
            obfuscatedNoClientMappingsIsNotIdentity(root);
            unreadableClientTxtIsParseFailed(root);
            nullGameDirIsMissingMetadata();
        } finally {
            deleteRecursively(root);
        }
    }

    /** (a) A present client.txt parses to a usable obfuscated table. */
    private static void obfuscatedClientTxtIsUsable(Path root) throws IOException {
        Path gameDir = gameDir(root, "obf-present");
        writeClientTxt(gameDir, "1.21.4", "net.minecraft.client.Foo -> a:\n");
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "1.21.4", KEEP);
        assertTrue(loaded.source() instanceof MappingSource.Obfuscated, "present client.txt -> OBFUSCATED");
        assertTrue(loaded.usable(), "obfuscated source is usable");
        assertEquals("a", loaded.table().runtimeClass("net.minecraft.client.Foo"),
                "obfuscated table resolves the mapped class");
    }

    /** (b) <id>.json with no client_mappings + version >= 26.1 -> identity runtime. */
    private static void calendarNoClientMappingsIsIdentity(Path root) throws IOException {
        Path gameDir = gameDir(root, "calendar-json");
        writeVersionJson(gameDir, "26.1", "{\"downloads\":{\"client\":{\"url\":\"x\"}}}");
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "26.1", KEEP);
        assertTrue(loaded.source() instanceof MappingSource.IdentityRuntime,
                "26.1 with no client_mappings -> IDENTITY_RUNTIME");
        assertTrue(loaded.usable(), "identity runtime is usable");
        assertEquals("net.minecraft.client.Foo",
                loaded.table().runtimeClass("net.minecraft.client.Foo"), "identity resolves to itself");
    }

    /** A calendar version with no metadata at all is still identity (the verifier layout). */
    private static void calendarWithoutMetadataIsIdentity(Path root) throws IOException {
        Path gameDir = gameDir(root, "calendar-bare");
        Files.createDirectories(gameDir.resolve("versions").resolve("26.1.2"));
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "26.1.2", KEEP);
        assertTrue(loaded.source() instanceof MappingSource.IdentityRuntime,
                "26.1.2 without metadata -> IDENTITY_RUNTIME (version-gated)");
        assertTrue(loaded.usable(), "calendar identity is usable without metadata");
    }

    /** (c) No <id>.json at all on an obfuscated version must NOT be identity (the G2 bug). */
    private static void obfuscatedWithoutMetadataIsNotIdentity(Path root) throws IOException {
        Path gameDir = gameDir(root, "obf-bare");
        Files.createDirectories(gameDir.resolve("versions").resolve("1.21.4"));
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "1.21.4", KEEP);
        assertFalse(loaded.source() instanceof MappingSource.IdentityRuntime,
                "missing metadata on 1.21.4 must NOT be identity");
        assertTrue(loaded.source() instanceof MappingSource.MissingMetadata,
                "missing metadata on 1.21.4 -> MISSING_METADATA");
        assertFalse(loaded.usable(), "missing metadata is not usable (safe-mode)");
        assertNull(loaded.table(), "no table when metadata is missing");
    }

    /** <id>.json present but no client_mappings on an obfuscated version is an error, not identity. */
    private static void obfuscatedNoClientMappingsIsNotIdentity(Path root) throws IOException {
        Path gameDir = gameDir(root, "obf-json-nomap");
        writeVersionJson(gameDir, "1.21.4", "{\"downloads\":{\"client\":{\"url\":\"x\"}}}");
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "1.21.4", KEEP);
        assertFalse(loaded.source() instanceof MappingSource.IdentityRuntime,
                "no client_mappings on 1.21.4 must NOT be identity");
        assertFalse(loaded.usable(), "no client_mappings on 1.21.4 is not usable");
    }

    /** (d) An unreadable (invalid UTF-8) client.txt is a parse failure, not identity. */
    private static void unreadableClientTxtIsParseFailed(Path root) throws IOException {
        Path gameDir = gameDir(root, "obf-corrupt");
        Path versionDir = gameDir.resolve("versions").resolve("1.21.4");
        Files.createDirectories(versionDir);
        Files.write(versionDir.resolve("client.txt"), new byte[] {(byte) 0xC3, (byte) 0x28});
        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "1.21.4", KEEP);
        assertTrue(loaded.source() instanceof MappingSource.ParseFailed,
                "corrupt client.txt -> PARSE_FAILED");
        assertFalse(loaded.usable(), "parse failure is not usable");
    }

    /**
     * The loader axis: NeoForge runs a full Mojmap (deobfuscated) runtime, so it resolves to the
     * identity namespace on an obfuscated-era version with NO client.txt — where vanilla would be
     * MISSING_METADATA. The loader overrides the version-based obfuscation decision.
     */
    @Test
    void neoForgeResolvesToIdentityRegardlessOfVersion() throws IOException {
        Path root = Files.createTempDirectory("loontail-mappings-neoforge");
        try {
            Path gameDir = gameDir(root, "neoforge-1.21.4");
            Files.createDirectories(gameDir.resolve("versions").resolve("1.21.4"));

            MappingProvider.Loaded vanilla = MappingProvider.loadCached(gameDir, "1.21.4", KEEP, Loader.VANILLA);
            assertFalse(vanilla.usable(), "vanilla 1.21.4 with no client.txt is safe-mode");

            MappingProvider.Loaded neoforge =
                    MappingProvider.loadCached(gameDir, "1.21.4", KEEP, Loader.NEOFORGE);
            assertTrue(neoforge.source() instanceof MappingSource.IdentityRuntime,
                    "NeoForge 1.21.4 -> IDENTITY_RUNTIME even without client.txt");
            assertTrue(neoforge.usable(), "NeoForge identity is usable");
            assertEquals("net.minecraft.client.Foo",
                    neoforge.table().runtimeClass("net.minecraft.client.Foo"),
                    "NeoForge identity resolves Mojmap to itself");
        } finally {
            deleteRecursively(root);
        }
    }

    /**
     * The loader axis for the obfuscated era: Fabric and Quilt run intermediary names, so a cached
     * client.txt is wrapped in the {@link IntermediaryNamespace}; vanilla uses the obfuscated table
     * directly. (The intermediary leg itself is exercised against a fake resolver in
     * {@code IntermediaryNamespaceTest}; here we only pin that classifyCache selects it by loader.)
     */
    @Test
    void fabricAndQuiltWrapTheObfuscatedTableInTheIntermediaryNamespace() throws IOException {
        Path root = Files.createTempDirectory("loontail-mappings-fabric");
        try {
            Path gameDir = gameDir(root, "fabric-1.21.4");
            writeClientTxt(gameDir, "1.21.4", "net.minecraft.client.Foo -> a:\n");

            MappingProvider.Loaded vanilla =
                    MappingProvider.loadCached(gameDir, "1.21.4", KEEP, Loader.VANILLA);
            assertTrue(vanilla.usable(), "vanilla obfuscated table is usable");
            assertFalse(vanilla.table() instanceof IntermediaryNamespace,
                    "vanilla uses the obfuscated table directly");

            for (Loader loader : new Loader[] {Loader.FABRIC, Loader.QUILT}) {
                MappingProvider.Loaded loaded =
                        MappingProvider.loadCached(gameDir, "1.21.4", KEEP, loader);
                assertTrue(loaded.usable(), loader + " obfuscated table is usable");
                assertTrue(loaded.table() instanceof IntermediaryNamespace,
                        loader + " wraps the obfuscated table in the intermediary namespace");
            }
        } finally {
            deleteRecursively(root);
        }
    }

    private static void nullGameDirIsMissingMetadata() {
        MappingProvider.Loaded loaded = MappingProvider.load(null, "1.21.4", KEEP);
        assertTrue(loaded.source() instanceof MappingSource.MissingMetadata,
                "null gameDir -> MISSING_METADATA");
        assertFalse(loaded.usable(), "null gameDir is not usable");
    }

    // --- fixtures ---------------------------------------------------------

    private static Path gameDir(Path root, String name) throws IOException {
        Path gameDir = root.resolve(name);
        Files.createDirectories(gameDir);
        return gameDir;
    }

    private static void writeClientTxt(Path gameDir, String version, String body) throws IOException {
        Path versionDir = gameDir.resolve("versions").resolve(version);
        Files.createDirectories(versionDir);
        Files.writeString(versionDir.resolve("client.txt"), body, StandardCharsets.UTF_8);
    }

    private static void writeVersionJson(Path gameDir, String version, String json) throws IOException {
        Path versionDir = gameDir.resolve("versions").resolve(version);
        Files.createDirectories(versionDir);
        Files.writeString(versionDir.resolve(version + ".json"), json, StandardCharsets.UTF_8);
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // best-effort cleanup of the temp fixture
                }
            });
        }
    }
}
