package com.loontail.network.build;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies that the shipped agent jar contains no test/build-scope classes and that
 * relocated shaded entries appear only under the correct prefix. Runs after shadowJar.
 */
class JarPurityGate {

    private static Path jarPath;
    private static List<String> entries;

    @BeforeAll
    static void locateJar() throws IOException {
        Path libs = Path.of(System.getProperty("user.dir"), "build", "libs");
        try (var stream = Files.list(libs)) {
            jarPath = stream
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No jar found in build/libs — run shadowJar first"));
        }
        try (ZipFile zf = new ZipFile(jarPath.toFile())) {
            entries = zf.stream()
                    .map(ZipEntry::getName)
                    .collect(Collectors.toList());
        }
    }

    @Test
    void noJUnitEntriesInJar() {
        List<String> violations = entries.stream()
                .filter(e -> e.startsWith("org/junit/")
                        || e.startsWith("org/opentest4j/")
                        || e.startsWith("org/apiguardian/"))
                .sorted()
                .toList();
        assertTrue(violations.isEmpty(),
                "Jar must not contain test-scope entries, found: " + violations);
    }

    @Test
    void noBareGsonEntriesInJar() {
        // gson must appear only under the shaded prefix, never at com/google/gson/
        List<String> violations = entries.stream()
                .filter(e -> e.startsWith("com/google/gson/"))
                .sorted()
                .toList();
        assertTrue(violations.isEmpty(),
                "Jar must not contain bare com/google/gson/ entries, found: " + violations);
    }

    @Test
    void noBareAsmEntriesInJar() {
        // asm must appear only under the shaded prefix, never at org/objectweb/asm/
        List<String> violations = entries.stream()
                .filter(e -> e.startsWith("org/objectweb/asm/"))
                .sorted()
                .toList();
        assertTrue(violations.isEmpty(),
                "Jar must not contain bare org/objectweb/asm/ entries, found: " + violations);
    }

    @Test
    void gsonAppearsOnlyUnderShadedPrefix() {
        List<String> gsonEntries = entries.stream()
                .filter(e -> e.contains("gson"))
                .filter(e -> !e.startsWith("com/loontail/network/agent/shaded/gson/")
                        && !e.equals("com/loontail/network/agent/shaded/gson")
                        && !e.equals("com/loontail/network/agent/shaded/"))
                .filter(e -> e.endsWith(".class"))
                .toList();
        assertTrue(gsonEntries.isEmpty(),
                "Gson classes must only appear under com/loontail/network/agent/shaded/gson/, found elsewhere: "
                        + gsonEntries);
    }

    @Test
    void asmAppearsOnlyUnderShadedPrefix() {
        List<String> asmEntries = entries.stream()
                .filter(e -> e.contains("/asm/") || e.contains("/asm$") || e.endsWith("/asm"))
                .filter(e -> !e.startsWith("com/loontail/network/agent/shaded/asm"))
                .filter(e -> e.endsWith(".class"))
                .toList();
        assertTrue(asmEntries.isEmpty(),
                "ASM classes must only appear under com/loontail/network/agent/shaded/asm/, found elsewhere: "
                        + asmEntries);
    }

    @Test
    void topLevelRootsAreExactly_com_loontail_metaInf() {
        // Only directories at depth 1 (entries matching exactly "word/")
        Set<String> roots = entries.stream()
                .filter(e -> e.matches("[^/]+/"))
                .collect(Collectors.toCollection(TreeSet::new));
        assertEquals(Set.of("com/", "loontail/", "META-INF/"), roots,
                "Top-level jar roots must be exactly com/, loontail/, META-INF/");
    }

    @Test
    void shadedGsonEntriesPresentInJar() {
        long count = entries.stream()
                .filter(e -> e.startsWith("com/loontail/network/agent/shaded/gson/") && e.endsWith(".class"))
                .count();
        assertTrue(count > 0,
                "Jar must contain relocated gson classes under com/loontail/network/agent/shaded/gson/");
    }

    @Test
    void shadedAsmEntriesPresentInJar() {
        long count = entries.stream()
                .filter(e -> e.startsWith("com/loontail/network/agent/shaded/asm/") && e.endsWith(".class"))
                .count();
        assertTrue(count > 0,
                "Jar must contain relocated asm classes under com/loontail/network/agent/shaded/asm/");
    }
}
