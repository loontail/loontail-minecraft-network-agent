package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberRef;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the CORE-not-ready -> UI-off half of the soft-degrade contract. CORE is non-degrading: in
 * production a CORE binding failure throws and the bridge never marks itself ready. The complementary
 * invariant pinned here, via the seam, is that no CORE-backed capability ({@code IN_GAME_UI},
 * {@code TOASTS}) reports supported unless CORE resolved — so a future adapter cannot light up the
 * overlay on a bindings snapshot whose CORE group is absent.
 */
class BridgeCoreFailDisablesUiTest {

    private static Capability[] coreCapabilities() {
        return new Capability[]{Capability.IN_GAME_UI, Capability.TOASTS};
    }

    @Test
    void coreNotReadyDisablesEveryCoreCapability() {
        // Bindings whose ready set has NO CORE group (only an optional one resolved).
        MinecraftBridge bridge =
                new MinecraftBridge(MinecraftBindings.of(new EnumMap<>(MemberRef.class),
                        EnumSet.of(FeatureGroup.SOUND)));

        for (Capability core : coreCapabilities()) {
            assertFalse(bridge.supports(core),
                    core + " must be off when CORE did not resolve (UI-off contract)");
        }
    }

    @Test
    void coreReadyEnablesEveryCoreCapability() {
        MinecraftBridge bridge =
                new MinecraftBridge(MinecraftBindings.of(new EnumMap<>(MemberRef.class),
                        EnumSet.of(FeatureGroup.CORE)));

        for (Capability core : coreCapabilities()) {
            assertTrue(bridge.supports(core), core + " must be on once CORE resolved");
            assertTrue(core.requiredGroup() == FeatureGroup.CORE, core + " is CORE-backed");
        }
    }
}
