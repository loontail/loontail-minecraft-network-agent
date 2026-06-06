package com.loontail.network.agent;

import com.loontail.network.core.model.Loader;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Detects the mod loader the agent is running under by probing for loader-infrastructure marker
 * classes. Those classes (Fabric's {@code FabricLoader}, FML's {@code FMLLoader}, …) are loader
 * machinery, never remapped by Minecraft's obfuscation, so their fully-qualified names are stable
 * across game versions — unlike {@code net.minecraft.*} classes.
 *
 * <p>Probe order is the contract: Quilt ships a Fabric compatibility layer (so Fabric's marker is
 * also present under Quilt), so Quilt is checked first; NeoForge and Forge share the {@code FMLLoader}
 * class name under different packages ({@code net.neoforged} vs {@code net.minecraftforge}), so they
 * are distinguished by package. Loader machinery present but unrecognized resolves to
 * {@link Loader#UNKNOWN}; no markers at all is {@link Loader#VANILLA}.
 */
public final class LoaderDetector {

    private static volatile Loader cached;

    private LoaderDetector() {
    }

    /**
     * Detect the loader once and cache it (a loader cannot change within a running JVM).
     *
     * <p>why: detection is best-effort and conservative. If it runs before a loader's marker classes
     * are visible, or under a classloader this can't reach, it falls back to VANILLA/UNKNOWN — which
     * the compatibility gate treats as "block" (an over-block, never a wrong allow), so a misdetect
     * degrades to a refused join, never an incompatible one. Marker classes ship on the launch
     * classpath, so {@code Class.forName} resolves them by presence without the loader having booted.
     */
    public static Loader detect() {
        Loader result = cached;
        if (result == null) {
            result = decide(LoaderDetector::isClassPresent);
            cached = result;
        }
        return result;
    }

    /** The pure decision over a class-presence predicate; the probe order is the contract. */
    static Loader decide(Predicate<String> classPresent) {
        if (classPresent.test("org.quiltmc.loader.api.QuiltLoader")) {
            return Loader.QUILT;
        }
        if (classPresent.test("net.fabricmc.loader.api.FabricLoader")) {
            return Loader.FABRIC;
        }
        if (classPresent.test("net.neoforged.fml.loading.FMLLoader")) {
            return Loader.NEOFORGE;
        }
        if (classPresent.test("net.minecraftforge.fml.loading.FMLLoader")) {
            return Loader.FORGE;
        }
        if (classPresent.test("cpw.mods.modlauncher.Launcher")
                || classPresent.test("net.fabricmc.loader.impl.launch.knot.Knot")) {
            return Loader.UNKNOWN;
        }
        return Loader.VANILLA;
    }

    /**
     * Whether {@code className} resolves on any classloader the agent can see, without initializing
     * it ({@code Class.forName(name, false, loader)} — no static init, no side effects). The agent's
     * own classloader may not see the loader's classes, so the context and system loaders are tried.
     */
    private static boolean isClassPresent(String className) {
        for (ClassLoader loader : classLoaders()) {
            if (loader == null) {
                continue;
            }
            try {
                Class.forName(className, false, loader);
                return true;
            } catch (Throwable notVisible) {
                // Not on this classloader — try the next.
            }
        }
        return false;
    }

    /**
     * The distinct classloaders to probe, each walked up its parent chain — a loader's marker class
     * may be loaded by the context, system, platform, or the agent's own loader (or an ancestor),
     * so probing all of them maximizes the chance of seeing it regardless of who loaded it.
     */
    private static Set<ClassLoader> classLoaders() {
        Set<ClassLoader> loaders = new LinkedHashSet<>();
        addChain(loaders, Thread.currentThread().getContextClassLoader());
        addChain(loaders, ClassLoader.getSystemClassLoader());
        addChain(loaders, ClassLoader.getPlatformClassLoader());
        addChain(loaders, LoaderDetector.class.getClassLoader());
        return loaders;
    }

    private static void addChain(Set<ClassLoader> loaders, ClassLoader start) {
        for (ClassLoader loader = start; loader != null; loader = loader.getParent()) {
            loaders.add(loader);
        }
    }
}
