package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Best-effort tripwire that the agent's premain thread performs NO unbounded network IO on a cold
 * mappings cache (W7-T06 / ADR-0013, audit agent-runtime#19). It drives {@link LoontailNetworkAgent#premain}
 * with a stub {@link Instrumentation}, a launch line ({@code sun.java.command}) pointing at a temp game
 * directory whose obfuscated version has NO cached {@code client.txt} but a version JSON whose
 * {@code client_mappings.url} points at a loopback {@link ServerSocket} that accepts a connection and then
 * stalls (never responds). Under the pre-fix synchronous download the premain thread would block on the
 * 60s request timeout against that stalling endpoint; under the cache-only premain
 * ({@link MappingProvider#loadCached}) it returns at once and the download is deferred to the background
 * {@link MappingProvider#prefetch} daemon.
 *
 * <p><strong>This is a tripwire, not a proof.</strong> It does not enumerate the transitive call graph; it
 * relies on a runtime probe (the premain thread must return promptly instead of blocking on the stalling
 * mappings endpoint, and must never produce a cached {@code client.txt} on the premain path). A regression
 * that reintroduced a different blocking call on the premain thread, or a download with a much shorter
 * timeout, could slip past it. It is strong enough to catch a re-introduction of the audited 60s premain
 * download (the regression it exists to guard).
 */
@Tag("integration")
class PremainNoIoTest {

    /** A recognised, obfuscated (non-deobfuscated) release: a cold cache here would otherwise download. */
    private static final String OBF_VERSION = "1.21.4";

    /** Comfortable budget: a cache-only premain returns in well under a second; the audited synchronous
     *  download blocks the premain thread on a 60s request timeout against the stalling endpoint. */
    private static final long PREMAIN_BUDGET_MILLIS = 20_000;

    private ServerSocket stallServer;
    private Thread accepter;
    private final List<Socket> accepted = new ArrayList<>();
    private final AtomicBoolean premainActive = new AtomicBoolean(false);
    private final AtomicBoolean connectedDuringPremain = new AtomicBoolean(false);
    private volatile boolean acceptRunning = true;
    private String savedCommand;

    @BeforeEach
    void startStallServer() throws IOException {
        // Accept connections and hold them open without ever responding, so any request to this
        // endpoint blocks the requester until its read/request timeout fires.
        stallServer = new ServerSocket(0, 0, InetAddress.getLoopbackAddress());
        accepter = new Thread(() -> {
            while (acceptRunning) {
                try {
                    Socket socket = stallServer.accept();
                    if (premainActive.get()) {
                        connectedDuringPremain.set(true);
                    }
                    synchronized (accepted) {
                        accepted.add(socket); // keep it open; do not respond
                    }
                } catch (IOException closed) {
                    return; // server closed in teardown
                }
            }
        }, "premain-no-io-stall-accept");
        accepter.setDaemon(true);
        accepter.start();
        savedCommand = System.getProperty("sun.java.command");
    }

    @AfterEach
    void stopStallServer() throws IOException {
        if (savedCommand == null) {
            System.clearProperty("sun.java.command");
        } else {
            System.setProperty("sun.java.command", savedCommand);
        }
        acceptRunning = false;
        if (stallServer != null) {
            stallServer.close();
        }
        synchronized (accepted) {
            for (Socket socket : accepted) {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // best-effort teardown
                }
            }
        }
    }

    @Test
    void premainDoesNotBlockOnAColdMappingsCache(@TempDir Path gameDir) throws Exception {
        Path versionDir = gameDir.resolve("versions").resolve(OBF_VERSION);
        Files.createDirectories(versionDir);
        // Cold cache: a version JSON whose mappings URL is HTTPS (so the pre-fix path would attempt
        // the download) and points at the stalling loopback endpoint, but NO client.txt on disk.
        String mappingsUrl = "https://127.0.0.1:" + stallServer.getLocalPort() + "/client.txt";
        String json = "{\"downloads\":{\"client_mappings\":{\"url\":\"" + mappingsUrl + "\"}}}";
        Files.writeString(versionDir.resolve(OBF_VERSION + ".json"), json, StandardCharsets.UTF_8);
        Path cachedClientTxt = versionDir.resolve("client.txt");

        System.setProperty("sun.java.command",
                "net.minecraft.client.main.Main --version " + OBF_VERSION + " --gameDir " + gameDir);
        resetPremainGuard();

        Throwable[] premainFailure = new Throwable[1];
        Thread premainThread = new Thread(() -> {
            premainActive.set(true);
            try {
                LoontailNetworkAgent.premain(null, recordingInstrumentation());
            } catch (Throwable failure) {
                premainFailure[0] = failure;
            } finally {
                // Flip the window closed from THIS thread the instant premain's synchronous body
                // returns, so the background prefetch daemon's later connect is not misattributed
                // to the premain thread (the timing assertion below is the race-free discriminator).
                premainActive.set(false);
            }
        }, "premain-no-io-under-test");
        premainThread.start();
        premainThread.join(PREMAIN_BUDGET_MILLIS);
        boolean returned = !premainThread.isAlive();

        assertTrue(returned, "premain must return promptly on a cold cache, not block on the mappings "
                + "download (it was still running after " + PREMAIN_BUDGET_MILLIS + "ms)");
        if (premainFailure[0] != null) {
            throw new AssertionError("premain threw instead of degrading to logging-only", premainFailure[0]);
        }
        assertFalse(connectedDuringPremain.get(),
                "no mappings connection was triggered synchronously while the premain thread ran");
        assertFalse(Files.isRegularFile(cachedClientTxt),
                "the premain (cache-only) path never wrote a client.txt for a cold cache");
    }

    /**
     * A no-op {@link Instrumentation} stub. {@code addTransformer} is the only method the agent calls,
     * and on a cold cache the cache-only premain disables the UI before reaching it; every other method
     * is unsupported. A {@link Proxy} keeps this resilient to JDK additions to the interface.
     */
    private static Instrumentation recordingInstrumentation() {
        InvocationHandler handler = (proxy, method, args) -> defaultReturn(method);
        return (Instrumentation) Proxy.newProxyInstance(
                Instrumentation.class.getClassLoader(),
                new Class<?>[] {Instrumentation.class},
                handler);
    }

    private static Object defaultReturn(Method method) {
        Class<?> returnType = method.getReturnType();
        if (returnType == boolean.class) {
            return false;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == Class[].class) {
            return new Class<?>[0];
        }
        return null;
    }

    /** Reset the agent's one-shot {@code started} guard so this test actually runs premain. */
    private static void resetPremainGuard() throws ReflectiveOperationException {
        Field started = LoontailNetworkAgent.class.getDeclaredField("started");
        started.setAccessible(true);
        started.setBoolean(null, false);
    }
}
