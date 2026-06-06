package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Exercises the ProGuard parser through {@link MappingProvider#load} with a tiny synthetic
 * client.txt: a class header, a field line, a no-prefix method, a method carrying the
 * optional {@code start:end:} line-number prefix, a class kept for class-only mapping,
 * and the miss-throws contract of {@code obf*}.
 */
class MappingsParseTest {

    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
    private static final String LEVEL = "net.minecraft.world.level.Level";

    private static final String CLIENT_TXT = """
            net.minecraft.client.Minecraft -> abc:
                net.minecraft.client.gui.Font font -> e
                net.minecraft.client.Minecraft getInstance() -> Q
                123:130:void fill(int,int,int,int,int) -> m
            net.minecraft.world.level.Level -> xyz:
                long gameTime -> g
            """;

    @Test
    void parsesProguardClientTxt() throws IOException {
        Path root = Files.createTempDirectory("loontail-mappings-parse");
        try {
            Path versionDir = root.resolve("versions").resolve("1.21.4");
            Files.createDirectories(versionDir);
            Files.writeString(versionDir.resolve("client.txt"), CLIENT_TXT, StandardCharsets.UTF_8);

            MappingProvider.Loaded loaded = MappingProvider.load(root, "1.21.4", Set.of(MINECRAFT));
            assertTrue(loaded.usable(), "synthetic client.txt parses");
            LoaderNaming mappings = loaded.table();

            assertEquals("abc", mappings.runtimeClass(MINECRAFT), "class header maps to obf name");
            assertEquals("e", mappings.runtimeField(MINECRAFT, "font"), "field maps to obf name");
            assertEquals("Q", mappings.runtimeMethod(MINECRAFT, "getInstance()"),
                    "no-prefix method maps to obf name");
            assertEquals("m", mappings.runtimeMethod(MINECRAFT, "fill(int,int,int,int,int)"),
                    "line-number-prefixed method maps to obf name");

            // Class headers are recorded for every class, even when members are not kept.
            assertEquals("xyz", mappings.runtimeClass(LEVEL), "non-kept class still maps its name");
            assertThrows(() -> mappings.runtimeField(LEVEL, "gameTime"),
                    "members of a non-kept class are not stored");

            // Method return types are recorded so the intermediary namespace can rebuild the
            // full official descriptor (object return and void are both captured).
            MappingTable table = (MappingTable) mappings;
            assertEquals("net.minecraft.client.Minecraft", table.mojReturnType(MINECRAFT, "getInstance()"),
                    "records the object return type");
            assertEquals("void", table.mojReturnType(MINECRAFT, "fill(int,int,int,int,int)"),
                    "records the void return type");
            assertThrows(() -> table.mojReturnType(MINECRAFT, "noSuch()"),
                    "no recorded return type throws");

            // A real (non-identity) table throws on a miss instead of echoing the name.
            assertThrows(() -> mappings.runtimeClass("net.minecraft.Nope"), "unmapped class throws");
            assertThrows(() -> mappings.runtimeMethod(MINECRAFT, "noSuch()"), "unmapped method throws");
        } finally {
            deleteRecursively(root);
        }
    }

    private static void assertThrows(Runnable action, String message) {
        try {
            action.run();
            fail(message + " — expected IllegalStateException");
        } catch (IllegalStateException expected) {
            // ok
        }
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
