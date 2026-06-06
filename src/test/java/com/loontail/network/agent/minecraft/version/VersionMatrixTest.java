package com.loontail.network.agent.minecraft.version;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Guards the committed support matrix ({@code config/minecraft-versions.json}, emitted by
 * {@code npm run verify:versions}). Asserts it is well-formed and internally consistent: every
 * entry records its profile, mapping kind, CORE group and all hook kinds; {@code coreOk}
 * agrees with the recorded CORE status; and the baseline is present and CORE-OK. SKIPs when
 * the matrix has not been generated (a fresh checkout), so the offline suite never fails on
 * its absence.
 */
class VersionMatrixTest {

    @Test
    void supportMatrixIsWellFormedAndConsistent() throws Exception {
        Path matrix = locate();
        if (matrix == null) {
            Assumptions.abort("config/minecraft-versions.json not found (run npm run verify:versions)");
        }

        JsonObject root = new Gson().fromJson(Files.readString(matrix, StandardCharsets.UTF_8),
                JsonObject.class);
        assertNotNull(root, "matrix parses to an object");
        String baseline = root.get("baseline").getAsString();
        JsonArray versions = root.getAsJsonArray("versions");
        assertTrue(versions != null && versions.size() > 0, "matrix has versions");

        boolean baselineSeen = false;
        for (JsonElement element : versions) {
            JsonObject version = element.getAsJsonObject();
            String id = version.get("id").getAsString();
            assertTrue(version.has("profileId") && version.has("mappingKind") && version.has("coreOk"),
                    id + " records profileId/mappingKind/coreOk");
            assertTrue(version.has("verified"), id + " records whether it is signature-verified");

            JsonObject groups = version.getAsJsonObject("groups");
            assertTrue(groups.has(FeatureGroup.CORE.name()), id + " records the CORE group");
            if (version.get("coreOk").getAsBoolean()) {
                assertTrue(groups.get(FeatureGroup.CORE.name()).getAsString().startsWith("OK"),
                        id + " coreOk=true must record CORE as OK");
            }

            // Identity-runtime rows (no client_mappings, e.g. 26.x) are not signature-verified — their
            // resolution is a tautology. Guard that the matrix never marks one verified, which also
            // catches a future obfuscated version silently misrecorded as identity.
            boolean identity = version.get("mappingKind").getAsString().equals("IDENTITY_RUNTIME");
            assertEquals(!identity, version.get("verified").getAsBoolean(),
                    id + " verified must be true only for obfuscated (real-mapping) rows");

            JsonObject hooks = version.getAsJsonObject("hooks");
            for (HookKind kind : HookKind.values()) {
                assertTrue(hooks.has(kind.name()), id + " records hook " + kind);
            }

            if (id.equals(baseline)) {
                baselineSeen = true;
                assertTrue(version.get("coreOk").getAsBoolean(), "baseline " + baseline + " is CORE OK");
                assertTrue(version.get("verified").getAsBoolean(),
                        "baseline " + baseline + " is signature-verified against real mappings");
            }
        }
        assertTrue(baselineSeen, "baseline " + baseline + " is present in the matrix");
    }

    private static Path locate() {
        String repoRoot = System.getProperty("loontail.repoRoot");
        if (repoRoot != null && !repoRoot.isBlank()) {
            Path fromProperty = Path.of(repoRoot, "config", "minecraft-versions.json");
            if (Files.isRegularFile(fromProperty)) {
                return fromProperty;
            }
        }
        Path fromCwd = Path.of("config", "minecraft-versions.json");
        return Files.isRegularFile(fromCwd) ? fromCwd : null;
    }
}
