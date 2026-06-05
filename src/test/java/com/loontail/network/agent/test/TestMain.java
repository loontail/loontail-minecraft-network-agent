package com.loontail.network.agent.test;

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
import com.loontail.network.core.NetworkConfigTest;
import com.loontail.network.core.model.NetworkStatusWireTest;
import com.loontail.network.core.presence.PresenceEpochRaceTest;
import com.loontail.network.core.presence.PresenceServiceStateTest;
import com.loontail.network.core.relay.RelayManagerCleanupTest;
import com.loontail.network.core.signaling.SignalingClientTest;
import com.loontail.network.core.signaling.SignalingHandshakeAuthTest;

import java.util.List;

/**
 * The offline test runner — no JUnit, no Minecraft. Runs every test, prints
 * PASS/FAIL/SKIP, and exits non-zero if anything failed. The mapping-level tests SKIP
 * (not fail) when no local {@code client.txt} is available.
 */
public final class TestMain {

    @FunctionalInterface
    private interface Body {
        void run() throws Exception;
    }

    private record Case(String name, Body body) {
    }

    public static void main(String[] args) {
        List<Case> cases = List.of(
                new Case("McVersion", McVersionTest::run),
                new Case("VersionProfiles", VersionProfilesTest::run),
                new Case("ProfileConsistency", ProfileConsistencyTest::run),
                new Case("AllProfilesConsistency", AllProfilesConsistencyTest::run),
                new Case("CoreBindingsAreOnlyOverlayEssentials", CoreBindingsAreOnlyOverlayEssentialsTest::run),
                new Case("NoOrphanFeatureGroup", NoOrphanFeatureGroupTest::run),
                new Case("EveryBindingReachable", EveryBindingReachableTest::run),
                new Case("VersionMatrix", VersionMatrixTest::run),
                new Case("Mappings(identity)", MappingsTest::run),
                new Case("MappingsLoadStates", MappingsLoadStatesTest::run),
                new Case("MappingsParse", MappingsParseTest::run),
                new Case("MappingsResolution(" + TestEnv.BASELINE + ")", MappingsResolutionTest::run),
                new Case("HookTargets(" + TestEnv.BASELINE + ")", HookTargetsTest::run),
                new Case("ScreenTransformerSmoke", ScreenTransformerSmokeTest::run),
                new Case("NetworkConfig", NetworkConfigTest::run),
                new Case("NetworkStatusWire", NetworkStatusWireTest::run),
                new Case("SignalingClient", SignalingClientTest::run),
                new Case("SignalingHandshakeAuth", SignalingHandshakeAuthTest::run),
                new Case("PresenceServiceState", PresenceServiceStateTest::run),
                new Case("PresenceEpochRace", PresenceEpochRaceTest::run),
                new Case("RelayManagerCleanup", RelayManagerCleanupTest::run),
                new Case("LaunchSessionSecurity", LaunchSessionSecurityTest::run),
                new Case("LaunchSessionParse", LaunchSessionParseTest::run),
                new Case("LangParity", LangParityTest::run),
                new Case("LangDuplicateKey", LangDuplicateKeyTest::run),
                new Case("UiText", UiTextTest::run),
                new Case("Theme", ThemeTest::run));

        int passed = 0;
        int failed = 0;
        int skipped = 0;
        for (Case test : cases) {
            try {
                test.body().run();
                System.out.println("[PASS] " + test.name());
                passed++;
            } catch (SkipException skip) {
                System.out.println("[SKIP] " + test.name() + " — " + skip.getMessage());
                skipped++;
            } catch (Throwable failure) {
                System.out.println("[FAIL] " + test.name());
                System.out.println("       " + failure.getMessage());
                failed++;
            }
        }

        System.out.println();
        System.out.println(passed + " passed, " + failed + " failed, " + skipped + " skipped");
        if (failed > 0) {
            System.exit(1);
        }
    }
}
