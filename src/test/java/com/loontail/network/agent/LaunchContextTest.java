package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;

/**
 * {@link LaunchContext#resolveMcVersion} normalizes a modded loader profile id to the base game
 * version via the profile json's {@code inheritsFrom}, and otherwise keeps the raw version.
 */
class LaunchContextTest {

    private static void writeVersionJson(Path gameDir, String versionId, String body) throws Exception {
        Path dir = gameDir.resolve("versions").resolve(versionId);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(versionId + ".json"), body, StandardCharsets.UTF_8);
    }

    @Test
    void followsInheritsFromForAFabricProfile(@TempDir Path gameDir) throws Exception {
        writeVersionJson(gameDir, "fabric-loader-0.19.3-1.21.4", "{\"inheritsFrom\":\"1.21.4\"}");
        assertEquals("1.21.4",
                LaunchContext.resolveMcVersion("fabric-loader-0.19.3-1.21.4", gameDir.toString()));
    }

    @Test
    void followsInheritsFromForAForgeProfile(@TempDir Path gameDir) throws Exception {
        writeVersionJson(gameDir, "1.21.4-forge-54.1.0", "{\"inheritsFrom\":\"1.21.4\",\"id\":\"x\"}");
        assertEquals("1.21.4",
                LaunchContext.resolveMcVersion("1.21.4-forge-54.1.0", gameDir.toString()));
    }

    @Test
    void keepsAPlainVanillaVersion(@TempDir Path gameDir) throws Exception {
        writeVersionJson(gameDir, "1.21.4", "{\"id\":\"1.21.4\",\"downloads\":{}}");
        assertEquals("1.21.4", LaunchContext.resolveMcVersion("1.21.4", gameDir.toString()));
    }

    @Test
    void keepsTheRawVersionWhenMetadataIsAbsentOrInputsAreNull() {
        assertEquals("1.21.4", LaunchContext.resolveMcVersion("1.21.4", null), "null gameDir");
        assertNull(LaunchContext.resolveMcVersion(null, "/games"), "null version");
        assertEquals("fabric-loader-0.19.3-1.21.4",
                LaunchContext.resolveMcVersion("fabric-loader-0.19.3-1.21.4", "/no/such/dir"),
                "missing version json → raw");
    }
}
