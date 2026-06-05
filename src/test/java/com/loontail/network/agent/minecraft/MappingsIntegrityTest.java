package com.loontail.network.agent.minecraft;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Characterization pin for {@link MappingProvider#load}'s download path, driven against a loopback
 * {@link HttpServer} on {@code 127.0.0.1:0}, fully offline. A temp gameDir holds a
 * {@code versions/<v>/<v>.json} whose {@code downloads.client_mappings.url} points at the test
 * server, so {@code MappingProvider.load(...)} actually downloads and caches a fake {@code client.txt}.
 *
 * <p>This pins TODAY's behavior so the W4 integrity fix (ADR-0024 / W4-T10) is attributable:
 * <ul>
 *   <li>the download performs NO SHA-1 / size verification — a body that matches no real digest is
 *       still accepted and parsed;</li>
 *   <li>the write is NON-ATOMIC: {@code ofFile} streams straight onto the final cache path
 *       ({@code versions/<v>/client.txt}), not a temp sibling that is then moved;</li>
 *   <li>the {@code MappingSource.usable()} contract and the {@link MappingSource.IdentityRuntime}
 *       (26.x deobfuscated) bypass are preserved — the calendar path never touches the network.</li>
 * </ul>
 *
 * <p>The assertions the W4 fix must satisfy (SHA-1 mismatch &rarr; safe-mode + cache deleted;
 * {@code http://} rejected as non-HTTPS; redirect followed) are present below as {@link Disabled}
 * "pending W4" tests so they document the target without failing today.
 */
@Tag("integration")
class MappingsIntegrityTest {

    private static final String OBF_VERSION = "1.21.4";
    private static final Set<String> KEEP = Set.of("net.minecraft.client.Foo");

    /** A minimal valid ProGuard mapping body whose bytes match no real client.txt SHA-1. */
    private static final String FAKE_CLIENT_TXT = "net.minecraft.client.Foo -> a:\n";

    private HttpServer server;
    private final AtomicInteger mappingsRequests = new AtomicInteger(0);

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String mappingsUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/client.txt";
    }

    /** Serve the fake client.txt body at /client.txt, counting how many times it is fetched. */
    private void serveClientTxt(String body) {
        server.createContext("/client.txt", countingHandler(body));
    }

    private HttpHandler countingHandler(String body) {
        return exchange -> {
            mappingsRequests.incrementAndGet();
            writeBody(exchange, body);
        };
    }

    private static void writeBody(HttpExchange exchange, String body) throws IOException {
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, payload.length);
        exchange.getResponseBody().write(payload);
        exchange.close();
    }

    private Path writeVersionJsonPointingAtServer(Path gameDir) throws IOException {
        Path versionDir = gameDir.resolve("versions").resolve(OBF_VERSION);
        Files.createDirectories(versionDir);
        String json = "{\"downloads\":{\"client_mappings\":{\"url\":\"" + mappingsUrl() + "\"}}}";
        Files.writeString(versionDir.resolve(OBF_VERSION + ".json"), json, StandardCharsets.UTF_8);
        return versionDir.resolve("client.txt");
    }

    // --- characterization of today's download behavior --------------------

    @Test
    void downloadsAndCachesClientTxtWithoutShaVerification(@TempDir Path gameDir) throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT);
        writeVersionJsonPointingAtServer(gameDir);

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertEquals(1, mappingsRequests.get(), "the missing client.txt triggers exactly one download");
        assertInstanceOf(MappingSource.Obfuscated.class, loaded.source(),
                "a 200 download yields an OBFUSCATED source (no digest gate today)");
        assertTrue(loaded.usable(), "the downloaded obfuscated source is usable");
        assertEquals("a", loaded.table().obfClass("net.minecraft.client.Foo"),
                "the downloaded table parses and resolves the mapped class");
    }

    @Test
    void writesTheBytesStraightOntoTheFinalCachePathNonAtomically(@TempDir Path gameDir)
            throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = writeVersionJsonPointingAtServer(gameDir);

        MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertTrue(Files.isRegularFile(cached),
                "the download lands directly on versions/<v>/client.txt (ofFile target)");
        assertEquals(FAKE_CLIENT_TXT, Files.readString(cached, StandardCharsets.UTF_8),
                "the served bytes are written verbatim to the cache path (no atomic temp+move today)");
    }

    @Test
    void identityRuntimeBypassNeverTouchesTheNetwork(@TempDir Path gameDir) throws IOException {
        // A calendar (>= 26.1) version with no metadata must short-circuit to IdentityRuntime
        // WITHOUT any download — the 26.x deobfuscated bypass the W4 split must preserve.
        Files.createDirectories(gameDir.resolve("versions").resolve("26.1.2"));

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, "26.1.2", KEEP);

        assertEquals(0, mappingsRequests.get(), "the identity (26.x) path performs no download");
        assertInstanceOf(MappingSource.IdentityRuntime.class, loaded.source(),
                "26.1.2 without metadata -> IDENTITY_RUNTIME");
        assertTrue(loaded.usable(), "identity runtime is usable");
        assertEquals("net.minecraft.client.Foo",
                loaded.table().obfClass("net.minecraft.client.Foo"),
                "identity resolves every name to itself (no obfuscation table)");
    }

    @Test
    void downloadFailureFromNon200IsSafeModeNotIdentity(@TempDir Path gameDir) throws IOException {
        // Characterize the existing non-200 handling: the obfuscated era drops to safe-mode
        // (DownloadFailed), never identity, and leaves no cached client.txt behind.
        server.createContext("/client.txt", exchange -> {
            mappingsRequests.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        Path cached = writeVersionJsonPointingAtServer(gameDir);

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertInstanceOf(MappingSource.DownloadFailed.class, loaded.source(),
                "a non-200 mappings response -> DOWNLOAD_FAILED");
        assertFalse(loaded.usable(), "a failed download is not usable (safe-mode)");
        assertNull(loaded.table(), "no table when the download failed");
        assertFalse(Files.isRegularFile(cached), "a non-200 download leaves no cached client.txt");
    }

    // --- target assertions the W4 integrity fix must satisfy (pending) ----

    @Test
    @Disabled("pending W4-T10: download must verify downloads.client_mappings.sha1 and drop to "
            + "safe-mode (DownloadFailed) + delete the cache on a mismatch")
    void shaMismatchDropsToSafeModeAndDeletesTheCache(@TempDir Path gameDir) throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT); // body whose SHA-1 will not match the declared sha1
        Path versionDir = gameDir.resolve("versions").resolve(OBF_VERSION);
        Files.createDirectories(versionDir);
        String json = "{\"downloads\":{\"client_mappings\":{\"url\":\"" + mappingsUrl()
                + "\",\"sha1\":\"0000000000000000000000000000000000000000\",\"size\":31}}}";
        Files.writeString(versionDir.resolve(OBF_VERSION + ".json"), json, StandardCharsets.UTF_8);
        Path cached = versionDir.resolve("client.txt");

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertInstanceOf(MappingSource.DownloadFailed.class, loaded.source(),
                "a SHA-1 mismatch must yield DOWNLOAD_FAILED");
        assertFalse(loaded.usable(), "a SHA-1 mismatch is not usable");
        assertFalse(Files.isRegularFile(cached), "a SHA-1 mismatch must delete the cached file");
    }

    @Test
    @Disabled("pending W4-T10: download must enforce HTTPS-only and reject an http:// "
            + "client_mappings url")
    void httpMappingsUrlIsRejected(@TempDir Path gameDir) throws IOException {
        serveClientTxt(FAKE_CLIENT_TXT);
        Path cached = writeVersionJsonPointingAtServer(gameDir); // mappingsUrl() is http://

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertFalse(loaded.usable(), "an http:// mappings url must be rejected (HTTPS-only)");
        assertEquals(0, mappingsRequests.get(), "no plaintext request is even attempted");
        assertFalse(Files.isRegularFile(cached), "a rejected url leaves no cached client.txt");
    }

    @Test
    @Disabled("pending W4-T10: download must follow a 3xx redirect (followRedirects(NORMAL))")
    void redirectIsFollowed(@TempDir Path gameDir) throws IOException {
        int port = server.getAddress().getPort();
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location",
                    "http://127.0.0.1:" + port + "/client.txt");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        serveClientTxt(FAKE_CLIENT_TXT);
        Path versionDir = gameDir.resolve("versions").resolve(OBF_VERSION);
        Files.createDirectories(versionDir);
        String json = "{\"downloads\":{\"client_mappings\":{\"url\":\"http://127.0.0.1:" + port
                + "/redirect\"}}}";
        Files.writeString(versionDir.resolve(OBF_VERSION + ".json"), json, StandardCharsets.UTF_8);

        MappingProvider.Loaded loaded = MappingProvider.load(gameDir, OBF_VERSION, KEEP);

        assertInstanceOf(MappingSource.Obfuscated.class, loaded.source(),
                "a redirected download must be followed and succeed");
        assertTrue(loaded.usable(), "the redirected download is usable");
    }
}
