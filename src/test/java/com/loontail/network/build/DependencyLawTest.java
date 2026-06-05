package com.loontail.network.build;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Dependency-law gate (ADR-0006/ADR-0020): {@code net-core} must import nothing from the
 * {@code agent} package, so core stays loader-agnostic and unit-testable in isolation; and the
 * UI must depend on the {@link com.loontail.network.agent.minecraft.McClient} port, never the
 * concrete {@code MinecraftBridge} reflective facade (ADR-0017), so the overlay can be exercised
 * against an in-memory fake.
 *
 * <p>Grep-simple by design — a line scan of the main source tree, NOT a transitive bytecode
 * analyzer. Scoped to {@code src/main/java/com/loontail/network/core} (+ the UI package); the
 * {@code bin/} and other non-source-set build dirs are out of scope because only the source set
 * is walked.
 */
class DependencyLawTest {

    private static final String FORBIDDEN_IMPORT = "import com.loontail.network.agent";
    private static final String CONCRETE_BRIDGE_IMPORT =
            "import com.loontail.network.agent.minecraft.MinecraftBridge";
    private static final String MC_CLIENT_IMPORT =
            "import com.loontail.network.agent.minecraft.McClient";
    // The deleted upward orchestrator static (W6-T07/T08): the UI reaches the orchestrator only
    // through the injected NetworkUiPort now, never up via a global accessor.
    private static final String ORCHESTRATOR_STATIC = "AgentClient";

    @Test
    void coreImportsNothingFromAgent() throws IOException {
        Path coreRoot = Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "core");
        assertTrue(Files.isDirectory(coreRoot),
                "core source root must exist: " + coreRoot);

        List<String> offenders = new ArrayList<>();
        try (var stream = Files.walk(coreRoot)) {
            for (Path file : (Iterable<Path>) stream
                    .filter(p -> p.getFileName().toString().endsWith(".java"))::iterator) {
                for (String line : Files.readAllLines(file)) {
                    if (line.contains(FORBIDDEN_IMPORT)) {
                        offenders.add(coreRoot.relativize(file) + ": " + line.strip());
                    }
                }
            }
        }

        if (!offenders.isEmpty()) {
            fail("core must not import from the agent package (ADR-0006); offenders:\n"
                    + String.join("\n", offenders));
        }
    }

    @Test
    void uiDependsOnMcClientPortNotConcreteBridge() throws IOException {
        Path uiRoot = Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft", "ui");
        assertTrue(Files.isDirectory(uiRoot), "UI source root must exist: " + uiRoot);

        List<String> offenders = new ArrayList<>();
        boolean usesPort = false;
        try (var stream = Files.walk(uiRoot)) {
            for (Path file : (Iterable<Path>) stream
                    .filter(p -> p.getFileName().toString().endsWith(".java"))::iterator) {
                for (String line : Files.readAllLines(file)) {
                    if (line.contains(CONCRETE_BRIDGE_IMPORT)) {
                        offenders.add(uiRoot.relativize(file) + ": " + line.strip());
                    }
                    if (line.contains(MC_CLIENT_IMPORT)) {
                        usesPort = true;
                    }
                }
            }
        }

        if (!offenders.isEmpty()) {
            fail("UI must depend on the McClient port, not the concrete MinecraftBridge (ADR-0017); "
                    + "offenders:\n" + String.join("\n", offenders));
        }
        assertTrue(usesPort, "UI must import the McClient port (the overlay's only Minecraft edge)");
    }

    @Test
    void uiDoesNotReachUpIntoTheOrchestratorStatic() throws IOException {
        Path uiRoot = Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft", "ui");
        assertTrue(Files.isDirectory(uiRoot), "UI source root must exist: " + uiRoot);

        List<String> offenders = new ArrayList<>();
        try (var stream = Files.walk(uiRoot)) {
            for (Path file : (Iterable<Path>) stream
                    .filter(p -> p.getFileName().toString().endsWith(".java"))::iterator) {
                for (String line : Files.readAllLines(file)) {
                    if (line.contains(ORCHESTRATOR_STATIC)) {
                        offenders.add(uiRoot.relativize(file) + ": " + line.strip());
                    }
                }
            }
        }

        if (!offenders.isEmpty()) {
            fail("UI must reach the orchestrator only via the injected NetworkUiPort, never up "
                    + "through the AgentClient static (ADR-0018/0010); offenders:\n"
                    + String.join("\n", offenders));
        }
    }
}
