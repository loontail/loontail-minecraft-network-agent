package com.loontail.network.agent.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/**
 * Locates a real Minecraft game directory containing the baseline version's
 * {@code client.txt}, so the mapping-level tests can run fully offline. Resolution
 * order: the {@code -Dloontail.gameDir} system property, then a scan of the
 * repo-relative {@code ../.minecraft/<instance>}. Returns {@code null} if none has
 * the baseline mappings (the dependent tests then SKIP rather than fail).
 */
public final class TestEnv {

    /** The version verified in CI/locally; its mappings are the resolution baseline. */
    public static final String BASELINE = "1.21.4";

    private TestEnv() {
    }

    public static Path gameDir() {
        String property = System.getProperty("loontail.gameDir");
        if (property != null && !property.isBlank() && hasBaseline(Path.of(property))) {
            return Path.of(property);
        }
        Path dotMinecraft = Path.of("..", ".minecraft");
        if (Files.isDirectory(dotMinecraft)) {
            try (Stream<Path> instances = Files.list(dotMinecraft)) {
                for (Path instance : instances.filter(Files::isDirectory).toList()) {
                    if (hasBaseline(instance)) {
                        return instance;
                    }
                }
            } catch (IOException ignored) {
                // fall through to null
            }
        }
        return null;
    }

    private static boolean hasBaseline(Path gameDir) {
        return Files.isRegularFile(gameDir.resolve("versions").resolve(BASELINE).resolve("client.txt"));
    }
}
