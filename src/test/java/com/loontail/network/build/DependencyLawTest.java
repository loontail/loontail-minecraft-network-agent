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
 * {@code agent} package, so core stays loader-agnostic and unit-testable in isolation.
 *
 * <p>Grep-simple by design — a line scan of the main source tree, NOT a transitive bytecode
 * analyzer. Scoped to {@code src/main/java/com/loontail/network/core}; the {@code bin/} and
 * other non-source-set build dirs are out of scope because only the source set is walked.
 */
class DependencyLawTest {

    private static final String FORBIDDEN_IMPORT = "import com.loontail.network.agent";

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
}
