package com.loontail.network.agent.minecraft.version;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Best-effort tripwire for ADR-0021's D-addprofile: a concrete Minecraft version string or era
 * branch ({@code 1.20.2}, {@code 1.21.9}, {@code 26.1}, …) must live ONLY in the {@code version}
 * package. Everywhere else the agent is written against the stable {@link MemberRef}/{@link Capability}
 * keys and asks {@link McVersion}/{@link VersionProfile} about the running version — it never re-derives
 * version knowledge from a literal. A leak here means the era knowledge has scattered and adding a new
 * version would no longer be "write one profile".
 *
 * <p>This is a tripwire, not a proof: it scans the {@code src/main/java} source set (EXCLUDING the
 * {@code version} package and any {@code bin/} output), strips comments (so the encouraged explanatory
 * era comments — the only legitimate source of a version literal outside the seam — don't trip it), and
 * fails if a version-shaped literal survives anywhere else, including a hardcoded {@code "1.21.9"}
 * string. It cannot catch an era branch expressed without a literal (e.g. a boolean threaded down from
 * the bridge), and a determined obfuscation could evade it; it exists to catch the easy, accidental
 * regression where someone writes {@code if (version.equals("1.21.9"))} outside the seam.
 */
class NoVersionLiteralLeakTest {

    /**
     * Version-shaped literals: a {@code 1.1x}/{@code 1.2x} release or a {@code 26.x+} calendar drop.
     * Anchored to those shapes (not any decimal) so an unrelated float/timeout is not a false hit.
     */
    private static final Pattern VERSION_LITERAL =
            Pattern.compile("\\b(?:1\\.1[0-9]|1\\.2[0-9]|2[6-9]\\.[0-9])\\b");

    @Test
    void noConcreteVersionLiteralLeaksOutsideTheVersionPackage() throws IOException {
        Path mainJava = mainSourceRoot();
        assertTrue(Files.isDirectory(mainJava), "src/main/java not found at " + mainJava);

        Path versionPackage = mainJava.resolve(Path.of(
                "com", "loontail", "network", "agent", "minecraft", "version"));

        List<String> leaks = new ArrayList<>();
        try (Stream<Path> files = Files.walk(mainJava)) {
            files.filter(NoVersionLiteralLeakTest::isJavaSource)
                    .filter(path -> !path.startsWith(versionPackage))
                    .forEach(path -> scan(mainJava, path, leaks));
        }

        assertTrue(leaks.isEmpty(),
                "concrete MC version literal(s) leaked outside the version package "
                        + "(write one VersionProfile instead of hardcoding an era):\n  "
                        + String.join("\n  ", leaks));
    }

    private static boolean isJavaSource(Path path) {
        if (!Files.isRegularFile(path) || !path.toString().endsWith(".java")) {
            return false;
        }
        for (Path part : path) {
            if (part.toString().equals("bin")) {
                return false;
            }
        }
        return true;
    }

    private static void scan(Path root, Path file, List<String> leaks) {
        String code;
        try {
            code = stripComments(Files.readString(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Matcher matcher = VERSION_LITERAL.matcher(code);
        while (matcher.find()) {
            int line = (int) code.substring(0, matcher.start()).chars().filter(c -> c == '\n').count() + 1;
            leaks.add(root.relativize(file) + ":" + line + " -> " + matcher.group());
        }
    }

    /**
     * Replace line and block comments with spaces (newlines preserved so reported line numbers stay
     * accurate); string and char literals are PRESERVED so a hardcoded {@code "1.21.9"} is caught. A
     * small state machine over the characters skips over literal bodies (so a {@code //} inside a
     * string is never mistaken for a comment) without blanking them — robust enough for a tripwire and
     * far less fragile than per-line regex stripping.
     */
    private static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int i = 0;
        int n = source.length();
        while (i < n) {
            char c = source.charAt(i);
            char next = i + 1 < n ? source.charAt(i + 1) : '\0';
            if (c == '/' && next == '/') {
                while (i < n && source.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && next == '*') {
                out.append("  ");
                i += 2;
                while (i < n && !(source.charAt(i) == '*' && i + 1 < n && source.charAt(i + 1) == '/')) {
                    out.append(source.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
                if (i < n) {
                    out.append("  ");
                    i += 2;
                }
            } else if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < n && source.charAt(i) != quote) {
                    out.append(source.charAt(i));
                    if (source.charAt(i) == '\\' && i + 1 < n) {
                        out.append(source.charAt(i + 1));
                        i += 2;
                        continue;
                    }
                    i++;
                }
                if (i < n) {
                    out.append(source.charAt(i));
                    i++;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static Path mainSourceRoot() {
        return Path.of(System.getProperty("user.dir"), "src", "main", "java");
    }
}
