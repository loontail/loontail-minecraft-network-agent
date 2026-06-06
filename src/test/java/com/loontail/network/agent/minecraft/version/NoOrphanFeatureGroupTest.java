package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.minecraft.version.profiles.Profile_1_20_2;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

/**
 * Every {@link FeatureGroup} must be reachable: it is either {@link FeatureGroup#CORE}
 * (mandatory) or the {@link Capability#requiredGroup()} of some capability. A group that
 * no capability maps to is an orphan whose bindings can never gate a feature — exactly
 * the defect the removed {@code HOVER} group had. This guard also asserts the converse:
 * every group the profile actually binds is claimed by a capability.
 */
class NoOrphanFeatureGroupTest {

    @Test
    void everyFeatureGroupIsClaimedByACapabilityOrCore() {
        EnumSet<FeatureGroup> claimed = EnumSet.of(FeatureGroup.CORE);
        for (Capability capability : Capability.values()) {
            claimed.add(capability.requiredGroup());
        }

        for (FeatureGroup group : FeatureGroup.values()) {
            assertTrue(claimed.contains(group),
                    group + " is orphaned: no Capability requires it (and it is not CORE)");
        }

        for (MemberBinding binding : new Profile_1_20_2().bindings()) {
            assertTrue(claimed.contains(binding.group()),
                    "binding " + binding.ref() + " is in unclaimed group " + binding.group());
        }
    }
}
