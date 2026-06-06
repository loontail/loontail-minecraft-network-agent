package com.loontail.network.agent;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.loontail.network.core.model.Loader;
import java.util.Set;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link LoaderDetector#decide} — the pure probe-order logic — against a fake class-presence
 * predicate (the real reflective probing can't be unit-tested without the loaders on the classpath).
 * The order is the contract: Quilt before Fabric (Quilt ships Fabric's marker via its compat layer),
 * NeoForge before Forge, unrecognized loader machinery → UNKNOWN, nothing → VANILLA.
 */
class LoaderDetectorTest {

    private static Predicate<String> present(String... classNames) {
        Set<String> set = Set.of(classNames);
        return set::contains;
    }

    @Test
    void noMarkersIsVanilla() {
        assertEquals(Loader.VANILLA, LoaderDetector.decide(present()));
    }

    @Test
    void fabricMarkerIsFabric() {
        assertEquals(Loader.FABRIC, LoaderDetector.decide(present("net.fabricmc.loader.api.FabricLoader")));
    }

    @Test
    void quiltOutranksTheFabricCompatLayer() {
        assertEquals(Loader.QUILT, LoaderDetector.decide(present(
                "org.quiltmc.loader.api.QuiltLoader",
                "net.fabricmc.loader.api.FabricLoader")),
                "under Quilt the Fabric marker is also present, but Quilt must win");
    }

    @Test
    void neoforgeAndForgeAreDistinguishedByPackage() {
        assertEquals(Loader.NEOFORGE,
                LoaderDetector.decide(present("net.neoforged.fml.loading.FMLLoader")));
        assertEquals(Loader.FORGE,
                LoaderDetector.decide(present("net.minecraftforge.fml.loading.FMLLoader")));
    }

    @Test
    void neoforgeOutranksForgeWhenBothPackagesSomehowResolve() {
        assertEquals(Loader.NEOFORGE, LoaderDetector.decide(present(
                "net.neoforged.fml.loading.FMLLoader",
                "net.minecraftforge.fml.loading.FMLLoader")));
    }

    @Test
    void unrecognizedLoaderMachineryIsUnknown() {
        assertEquals(Loader.UNKNOWN, LoaderDetector.decide(present("cpw.mods.modlauncher.Launcher")));
        assertEquals(Loader.UNKNOWN,
                LoaderDetector.decide(present("net.fabricmc.loader.impl.launch.knot.Knot")));
    }
}
