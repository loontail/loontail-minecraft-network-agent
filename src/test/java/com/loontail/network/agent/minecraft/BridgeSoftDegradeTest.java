package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberRef;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the soft-degrade contract of {@link MinecraftBridge} through the test seam: each optional
 * {@link FeatureGroup} degrades independently, and {@link MinecraftBridge#supports(Capability)} is
 * true for a capability if and only if that capability's required group fully resolved. The half-
 * degraded case pins that {@code supports} is gated on the group being marked ready, not on whether
 * an individual handle happens to be present — the group-atomic boundary the W6 adapter split keeps.
 */
class BridgeSoftDegradeTest {

    private static MinecraftBridge bridgeWith(EnumSet<FeatureGroup> ready, Map<MemberRef, Object> handles) {
        return new MinecraftBridge(MinecraftBindings.of(handles, ready));
    }

    @Test
    void supportsIsTrueExactlyForReadyGroups() {
        EnumSet<FeatureGroup> ready = EnumSet.of(FeatureGroup.CORE, FeatureGroup.AVATARS, FeatureGroup.SOUND);
        MinecraftBridge bridge = bridgeWith(ready, new EnumMap<>(MemberRef.class));

        for (Capability capability : Capability.values()) {
            boolean expected = ready.contains(capability.requiredGroup());
            assertEquals(expected, bridge.supports(capability),
                    capability + " support must equal readiness of its group " + capability.requiredGroup());
        }
    }

    @Test
    void eachOptionalGroupDegradesIndependently() {
        for (FeatureGroup optional : FeatureGroup.values()) {
            if (optional == FeatureGroup.CORE) {
                continue;
            }
            EnumSet<FeatureGroup> ready = EnumSet.of(FeatureGroup.CORE, optional);
            MinecraftBridge bridge = bridgeWith(ready, new EnumMap<>(MemberRef.class));

            for (Capability capability : Capability.values()) {
                FeatureGroup group = capability.requiredGroup();
                boolean expected = group == FeatureGroup.CORE || group == optional;
                assertEquals(expected, bridge.supports(capability),
                        "with only CORE+" + optional + " ready, " + capability
                                + " support must be " + expected);
            }
        }
    }

    @Test
    void halfResolvedGroupIsGatedOnGroupReadinessNotHandlePresence() {
        // INTEGRATED_SERVER is NOT marked ready, yet one of its handles is present in the map.
        // The group-atomic contract: supports(WORLD_HOSTING) must stay false (the group did not
        // fully resolve), even though has(ref) reports that one ref individually.
        Map<MemberRef, Object> handles = new EnumMap<>(MemberRef.class);
        handles.put(MemberRef.SERVER_PLAYER_LIST, new Object());
        EnumSet<FeatureGroup> ready = EnumSet.of(FeatureGroup.CORE);

        MinecraftBridge bridge = bridgeWith(ready, handles);

        assertFalse(bridge.supports(Capability.WORLD_HOSTING),
                "a half-resolved INTEGRATED_SERVER group must be gated off");
        assertTrue(bridge.isReady(), "the bridge itself is ready (CORE resolved)");
        assertTrue(bridge.supports(Capability.IN_GAME_UI), "CORE-backed capability stays on");
    }
}
