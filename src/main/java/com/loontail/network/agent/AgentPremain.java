package com.loontail.network.agent;

import java.io.InputStream;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.jar.JarFile;

/**
 * The {@code -javaagent} entry point. Kept deliberately free of any reference to the
 * {@code com.loontail.bridge} types (and to {@code LoontailNetworkAgent}'s bridge-touching methods)
 * so that the JVM can link and <em>verify</em> THIS class without loading them.
 *
 * <p><strong>Why a separate shim.</strong> The JVM links and verifies every method of the Premain-Class
 * before it invokes {@code premain}. The hook bridge ({@code com.loontail.bridge.LoontailHooks} +
 * {@code HookSink}) ships only inside a nested {@code loontail-bridge.jar} and is NOT on the agent's
 * app/system classpath — it is appended to the bootstrap classloader here, in {@code premain}. If the
 * Premain-Class referenced the bridge (directly, or via {@code LoontailNetworkAgent.setupUi}'s
 * {@code new HookDispatcher(...)} + {@code LoontailHooks.setSink(...)}), verifying it would force-load
 * {@code HookSink} <em>before</em> premain could append it — and the whole agent would fail to start
 * ("processing of -javaagent failed", a fatal native error). So this shim appends the bridge first,
 * then hands off to {@link LoontailNetworkAgent} via a lazily-resolved static call: that class (and the
 * bridge it references) is only loaded once the bridge is already on the bootstrap loader.
 */
public final class AgentPremain {

    private AgentPremain() {
    }

    public static void premain(String agentArgs, Instrumentation instrumentation) {
        if (instrumentation != null) {
            appendHookBridge(instrumentation);
        }
        LoontailNetworkAgent.premain(agentArgs, instrumentation);
    }

    /**
     * Append the bundled {@code loontail-bridge.jar} (the {@code java.base}-only hook bridge) to the
     * bootstrap classloader, the shared parent of every loader's classloader. Best-effort and
     * {@link System#out}-only: it must not touch {@code AgentLog} or any other {@code com.loontail} class,
     * to keep the bridge the first {@code com.loontail.bridge} code the JVM ever needs. On failure the
     * agent degrades to safe-mode when {@code LoontailHooks} later fails to resolve in {@code setupUi}.
     */
    private static void appendHookBridge(Instrumentation instrumentation) {
        try (InputStream bridge =
                AgentPremain.class.getResourceAsStream("/loontail/network/loontail-bridge.jar")) {
            if (bridge == null) {
                System.out.println("[LoontailNetwork] hook bridge jar not bundled - the in-game UI will "
                        + "be unavailable");
                return;
            }
            Path tmp = Files.createTempFile("loontail-bridge", ".jar");
            tmp.toFile().deleteOnExit();
            Files.copy(bridge, tmp, StandardCopyOption.REPLACE_EXISTING);
            instrumentation.appendToBootstrapClassLoaderSearch(new JarFile(tmp.toFile()));
            System.out.println("[LoontailNetwork] hook bridge appended to the bootstrap classloader ("
                    + tmp + ")");
        } catch (Exception failure) {
            System.out.println("[LoontailNetwork] could not append the hook bridge to the bootstrap "
                    + "classloader: " + failure);
        }
    }
}
