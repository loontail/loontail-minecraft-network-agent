package com.loontail.network.build;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies the agent jar manifest carries exactly the required Java Agent attributes
 * and does NOT carry agentmain / Agent-Class (premain-only is the sanctioned attach
 * mode — agentmain would be a silent no-op with canRetransform=false, ADR-0001).
 */
class ManifestPurityTest {

    private static Manifest manifest;

    @BeforeAll
    static void loadManifest() throws IOException {
        Path libs = Path.of(System.getProperty("user.dir"), "build", "libs");
        Path jar;
        try (var stream = Files.list(libs)) {
            jar = stream
                    .filter(p -> p.getFileName().toString().endsWith(".jar"))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("No jar found in build/libs — run shadowJar first"));
        }
        try (JarFile jf = new JarFile(jar.toFile())) {
            manifest = jf.getManifest();
        }
        assertNotNull(manifest, "MANIFEST.MF must be present in the jar");
    }

    @Test
    void premainClassIsSet() {
        // AgentPremain is the thin shim that appends the bootstrap hook bridge BEFORE loading
        // LoontailNetworkAgent (which references the bridge); see AgentPremain for why it must be a
        // separate, bridge-free Premain-Class.
        String value = manifest.getMainAttributes().getValue("Premain-Class");
        assertEquals("com.loontail.network.agent.AgentPremain", value,
                "Premain-Class must be set to AgentPremain");
    }

    @Test
    void canRedefineClassesIsFalse() {
        String value = manifest.getMainAttributes().getValue("Can-Redefine-Classes");
        assertEquals("false", value,
                "Can-Redefine-Classes must be false");
    }

    @Test
    void canRetransformClassesIsFalse() {
        String value = manifest.getMainAttributes().getValue("Can-Retransform-Classes");
        assertEquals("false", value,
                "Can-Retransform-Classes must be false");
    }

    @Test
    void noAgentClassAttribute() {
        // Agent-Class triggers agentmain dynamic attach; with canRetransform=false it
        // would be a silent no-op trap and JDK 21+ emits a warning (ADR-0001).
        String value = manifest.getMainAttributes().getValue("Agent-Class");
        assertNull(value,
                "Agent-Class must NOT be present in the manifest (premain-only agent)");
    }

    @Test
    void noAgentmainTokenInManifestValues() {
        // Belt-and-suspenders: scan all main attribute values for the literal token.
        boolean found = manifest.getMainAttributes().entrySet().stream()
                .anyMatch(e -> e.getValue().toString().toLowerCase().contains("agentmain"));
        assertFalse(found,
                "No manifest value should reference agentmain");
    }
}
