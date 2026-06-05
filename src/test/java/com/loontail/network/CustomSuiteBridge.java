package com.loontail.network;

import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.loontail.network.agent.LangDuplicateKeyTest;
import com.loontail.network.agent.LangParityTest;
import com.loontail.network.agent.LaunchSessionParseTest;
import com.loontail.network.agent.LaunchSessionSecurityTest;
import com.loontail.network.agent.minecraft.EveryBindingReachableTest;
import com.loontail.network.agent.minecraft.MappingsLoadStatesTest;
import com.loontail.network.agent.minecraft.MappingsParseTest;
import com.loontail.network.agent.minecraft.MappingsResolutionTest;
import com.loontail.network.agent.minecraft.MappingsTest;
import com.loontail.network.agent.minecraft.hooks.HookTargetsTest;
import com.loontail.network.agent.minecraft.hooks.ScreenTransformerSmokeTest;
import com.loontail.network.agent.minecraft.ui.ThemeTest;
import com.loontail.network.agent.minecraft.ui.UiTextTest;
import com.loontail.network.agent.minecraft.version.AllProfilesConsistencyTest;
import com.loontail.network.agent.minecraft.version.CoreBindingsAreOnlyOverlayEssentialsTest;
import com.loontail.network.agent.minecraft.version.McVersionTest;
import com.loontail.network.agent.minecraft.version.NoOrphanFeatureGroupTest;
import com.loontail.network.agent.minecraft.version.ProfileConsistencyTest;
import com.loontail.network.agent.minecraft.version.VersionMatrixTest;
import com.loontail.network.agent.minecraft.version.VersionProfilesTest;
import com.loontail.network.agent.test.SkipException;
import com.loontail.network.core.NetworkConfigTest;
import com.loontail.network.core.model.NetworkStatusWireTest;
import com.loontail.network.core.presence.PresenceEpochRaceTest;
import com.loontail.network.core.presence.PresenceServiceStateTest;
import com.loontail.network.core.relay.RelayManagerCleanupTest;
import com.loontail.network.core.signaling.SignalingClientTest;
import com.loontail.network.core.signaling.SignalingHandshakeAuthTest;
import java.util.stream.Stream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.function.Executable;

// why: bridges the dependency-free custom suite onto the JUnit platform as named dynamic
// tests so `gradlew test` runs all of it, until each case is promoted to a first-class
// @Test (Wave 6). Mirrors the legacy TestMain registry; a SkipException (cached client.txt
// absent) becomes a JUnit assumption so the case reports skipped, not failed.
final class CustomSuiteBridge {

    @TestFactory
    Stream<DynamicTest> customSuite() {
        return Stream.of(
                dynamicTest("McVersion", skippable(McVersionTest::run)),
                dynamicTest("VersionProfiles", skippable(VersionProfilesTest::run)),
                dynamicTest("ProfileConsistency", skippable(ProfileConsistencyTest::run)),
                dynamicTest("AllProfilesConsistency", skippable(AllProfilesConsistencyTest::run)),
                dynamicTest("CoreBindingsAreOnlyOverlayEssentials",
                        skippable(CoreBindingsAreOnlyOverlayEssentialsTest::run)),
                dynamicTest("NoOrphanFeatureGroup", skippable(NoOrphanFeatureGroupTest::run)),
                dynamicTest("EveryBindingReachable", skippable(EveryBindingReachableTest::run)),
                dynamicTest("VersionMatrix", skippable(VersionMatrixTest::run)),
                dynamicTest("Mappings", skippable(MappingsTest::run)),
                dynamicTest("MappingsLoadStates", skippable(MappingsLoadStatesTest::run)),
                dynamicTest("MappingsParse", skippable(MappingsParseTest::run)),
                dynamicTest("MappingsResolution", skippable(MappingsResolutionTest::run)),
                dynamicTest("HookTargets", skippable(HookTargetsTest::run)),
                dynamicTest("ScreenTransformerSmoke", skippable(ScreenTransformerSmokeTest::run)),
                dynamicTest("NetworkConfig", skippable(NetworkConfigTest::run)),
                dynamicTest("NetworkStatusWire", skippable(NetworkStatusWireTest::run)),
                dynamicTest("SignalingClient", skippable(SignalingClientTest::run)),
                dynamicTest("SignalingHandshakeAuth", skippable(SignalingHandshakeAuthTest::run)),
                dynamicTest("PresenceServiceState", skippable(PresenceServiceStateTest::run)),
                dynamicTest("PresenceEpochRace", skippable(PresenceEpochRaceTest::run)),
                dynamicTest("RelayManagerCleanup", skippable(RelayManagerCleanupTest::run)),
                dynamicTest("LaunchSessionSecurity", skippable(LaunchSessionSecurityTest::run)),
                dynamicTest("LaunchSessionParse", skippable(LaunchSessionParseTest::run)),
                dynamicTest("LangParity", skippable(LangParityTest::run)),
                dynamicTest("LangDuplicateKey", skippable(LangDuplicateKeyTest::run)),
                dynamicTest("UiText", skippable(UiTextTest::run)),
                dynamicTest("Theme", skippable(ThemeTest::run)));
    }

    private static Executable skippable(Executable body) {
        return () -> {
            try {
                body.execute();
            } catch (SkipException skip) {
                Assumptions.abort(skip.getMessage());
            }
        };
    }
}
