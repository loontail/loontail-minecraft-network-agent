package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Token-never-leaked tripwire (W8-T01, audit xcut-security#70 / agent-config#26): the Minecraft
 * access token, {@code xuid}, and {@code clientId} are present on the JVM launch line but must
 * never be read into a field, logged, or sent. This test pins that "never-read" contract two ways.
 *
 * <p><strong>1. A best-effort source scan</strong> over {@code sourceSets.main}
 * ({@code src/main/java/com/loontail/network}) for the three forbidden bare identifiers
 * {@code accessToken} / {@code xuid} / {@code clientId}, failing on any occurrence that reads, logs,
 * or sends them. The single sanctioned site is {@link LaunchSession} — the launch-arg whitelist,
 * where these tokens are NAMED only to be dropped in the {@code default ->} exclusion branch (and in
 * the class Javadoc documenting that exclusion). That one file is the explicit all-list entry; even
 * there the matching lines must never sit in a log / HTTP-body / URI context.
 *
 * <p>This is a grep, NOT a semantic taint analysis: it is a coarse tripwire, deliberately not a
 * call-graph / dataflow engine with false-confidence modes. It catches the regression it exists to
 * guard — a token reintroduced into a {@code log.}/{@code AgentLog}/request-body/URI site, or read
 * into a new field outside the whitelist — and is intentionally simple enough to be obviously correct.
 *
 * <p><strong>2. The behavioral contract</strong>, aligned with {@link LaunchSessionSecurityTest}: a
 * full client command including {@code --accessToken}/{@code --xuid}/{@code --clientId} leaves none
 * of those secrets in any parsed {@link LaunchSession.Result} field, while the safe args
 * (uuid/username/version) are read. It also pins the dev-gated online-mode invariant
 * {@code devMode=false ⇒ online=true}: with default settings the {@link HostController} advertise
 * path drives {@code setServerOnlineMode(server, true)} (only authenticated accounts may join), and
 * only an explicit {@code devMode=true} flips it to offline.
 */
final class SecuritySourceScanTest {

    /** The three secrets that ride the launch line but must never be read/logged/sent. */
    private static final Pattern FORBIDDEN =
            Pattern.compile("\\b(accessToken|xuid|clientId)\\b");

    /**
     * The single sanctioned site: the launch-arg whitelist names these flags only to drop them. A
     * match anywhere else in the main source set is a violation.
     */
    private static final String SAFE_SITE = "LaunchSession.java";

    /**
     * A read/log/send context: if a forbidden identifier shares a line with any of these, it is being
     * routed somewhere it must never go (a log call, an HTTP request body, a URI, or an auth header).
     */
    private static final Pattern LEAK_CONTEXT = Pattern.compile(
            "AgentLog|\\.info\\(|\\.warn\\(|\\.error\\(|\\.debug\\(|"
                    + "BodyPublishers|HttpRequest|\\bURI\\b|\\buri\\(|Authorization|setRequestProperty|header\\(");

    private static Path mainSourceRoot() {
        return Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network");
    }

    // --- 1. the source scan -------------------------------------------------

    @Test
    void noForbiddenTokenIsReadLoggedOrSentOutsideTheLaunchSessionWhitelist() throws IOException {
        Path root = mainSourceRoot();
        assertTrue(Files.isDirectory(root), "main source root must exist: " + root);

        List<String> offenders = new ArrayList<>();
        int safeSiteMatches = 0;
        try (var stream = Files.walk(root)) {
            for (Path file : (Iterable<Path>) stream
                    .filter(p -> p.getFileName().toString().endsWith(".java"))::iterator) {
                String fileName = file.getFileName().toString();
                List<String> lines = Files.readAllLines(file);
                for (int i = 0; i < lines.size(); i++) {
                    String line = lines.get(i);
                    if (!FORBIDDEN.matcher(line).find()) {
                        continue;
                    }
                    String where = root.relativize(file) + ":" + (i + 1);
                    if (fileName.equals(SAFE_SITE)) {
                        // why: the one allowed site names the flags only to drop them — but even here
                        // the identifier must never sit in a log/HTTP/URI context.
                        if (LEAK_CONTEXT.matcher(line).find()) {
                            offenders.add(where + " (forbidden token in a leak context inside the "
                                    + "whitelist site): " + line.strip());
                        } else {
                            safeSiteMatches++;
                        }
                    } else {
                        String reason = LEAK_CONTEXT.matcher(line).find()
                                ? " (READ/LOG/SEND context)"
                                : "";
                        offenders.add(where + reason + ": " + line.strip());
                    }
                }
            }
        }

        if (!offenders.isEmpty()) {
            fail("accessToken/xuid/clientId must never be read, logged, or sent outside the "
                    + "LaunchSession launch-arg whitelist (audit xcut-security#70); offenders:\n"
                    + String.join("\n", offenders));
        }
        // The whitelist site must still carry the documented exclusion (a self-check that the scan
        // is actually exercising the one safe site, not silently matching nothing).
        assertTrue(safeSiteMatches > 0,
                "the LaunchSession whitelist must still name the dropped tokens (none found — has the "
                        + "exclusion been removed or renamed?)");
    }

    // --- 2a. the parse behavioral contract (aligned with LaunchSessionSecurityTest) ----

    @Test
    void secretsNeverLandInAParsedFieldWhileSafeArgsAreRead() {
        String saved = System.getProperty("sun.java.command");
        try {
            System.setProperty("sun.java.command",
                    "net.minecraft.client.main.Main --username Steve "
                            + "--uuid 069a79f444e94726a5befca90e38aaf5 --version 1.21.4 "
                            + "--accessToken SECRETTOKEN123 --userType msa "
                            + "--xuid XUID987 --clientId CLIENT654 --gameDir C:\\mc");

            LaunchSession.Result result = LaunchSession.read();
            String[] secrets = {"SECRETTOKEN123", "XUID987", "CLIENT654"};
            String[] fields = {
                    String.valueOf(result.gameDir()),
                    String.valueOf(result.minecraftVersion()),
                    String.valueOf(result.session() == null ? "" : result.session().minecraftUuid()),
                    String.valueOf(result.session() == null ? "" : result.session().username()),
                    String.valueOf(result.session() == null ? "" : result.session().accountType()),
            };
            for (String secret : secrets) {
                for (String field : fields) {
                    assertFalse(field.contains(secret),
                            "secret '" + secret + "' must not appear in a parsed field (was '" + field + "')");
                }
            }

            assertEquals("1.21.4", result.minecraftVersion(), "version is read");
            assertEquals("Steve", result.session().username(), "username is read");
            assertNotNull(result.session().minecraftUuid(), "uuid is read");
        } finally {
            if (saved == null) {
                System.clearProperty("sun.java.command");
            } else {
                System.setProperty("sun.java.command", saved);
            }
        }
    }

    // --- 2b. the dev-gated online-mode contract: devMode=false ⇒ online=true ----

    @Test
    void defaultSettingsHostInOnlineModeOnlyDevModeGoesOffline() {
        // Production default: an empty source + no inline arg ⇒ devMode is false.
        JoinControllerFixture prod = new JoinControllerFixture();
        assertFalse(prod.runtime.settings().devMode(),
                "production default settings have devMode=false (only authenticated accounts may join)");
        HostController online = host(prod, true);
        advertiseAnOpenLanWorld(prod, online);
        assertEquals(Boolean.TRUE, prod.bridge.lastOnlineMode,
                "devMode=false ⇒ the hosted world is set online (setServerOnlineMode(server, true))");

        // The converse, proving the gate is `!devMode` and not a hardcoded true: an explicit
        // devMode=true arg flips the hosted world to offline so offline test accounts can join.
        JoinControllerFixture dev = new JoinControllerFixture();
        HostController offline = host(devModeRuntime(dev), dev, true);
        advertiseAnOpenLanWorld(dev, offline);
        assertEquals(Boolean.FALSE, dev.bridge.lastOnlineMode,
                "devMode=true ⇒ the hosted world is set offline (dev: offline accounts allowed)");
    }

    private static HostController host(JoinControllerFixture f, boolean bootstrapped) {
        return host(f.runtime, f, bootstrapped);
    }

    private static HostController host(AgentRuntime runtime, JoinControllerFixture f,
                                       boolean bootstrapped) {
        return new HostController(f.bridge, runtime, f.ui, Clock.systemUTC(),
                f.background, () -> bootstrapped);
    }

    /**
     * Re-wire the fixture's already-built collaborators under {@code devMode=true} settings (the only
     * field that changes), so the dev-mode online-gate is driven without rebuilding the graph.
     */
    private static AgentRuntime devModeRuntime(JoinControllerFixture f) {
        AgentSettings dev = AgentSettings.from(key -> null, AgentArgs.parse("devMode=true"));
        return new AgentRuntime(dev, f.runtime.httpClient(), f.runtime.scheduler(),
                f.runtime.session(), f.runtime.api(), f.runtime.presence(), f.runtime.relay(),
                f.runtime.join(), f.runtime.localIdentity());
    }

    /** Drive the host advertise tick on an open-to-LAN world so the online-mode is applied once. */
    private static void advertiseAnOpenLanWorld(JoinControllerFixture f, HostController host) {
        f.bridge.server = new Object();
        f.bridge.serverPublished = true;
        f.bridge.serverPort = 25565;
        host.onClientTick(f.controller);
        assertEquals(1, ((JoinControllerFixture.FakePresence) f.runtime.presence()).openWorldCalls.size(),
                "the world is advertised exactly once");
    }
}
