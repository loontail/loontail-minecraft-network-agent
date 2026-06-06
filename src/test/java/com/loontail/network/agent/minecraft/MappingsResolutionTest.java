package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberKind;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.loontail.network.agent.minecraft.version.profiles.Profile_1_20_2;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.test.TestEnv;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The Layer-1 offline check: every {@link MemberBinding} the modern profile declares
 * must resolve in the REAL Mojang mappings for {@link TestEnv#BASELINE} (no Minecraft
 * launched, no class loaded — only {@code client.txt}). This catches a binding whose
 * Mojmap class/method/field name or signature is wrong or has drifted.
 *
 * <p>Only members Mojang actually obfuscates are required to map: {@code net.minecraft.*}
 * and {@code com.mojang.blaze3d.*}. Library types ({@code com.mojang.authlib}, JDK) are
 * loaded by their real name at runtime, so they are not expected in the mappings.
 */
@Tag("contract")
class MappingsResolutionTest {

    @Test
    void everyBindingResolvesAgainstTheBaselineMappings() {
        Path gameDir = TestEnv.gameDir();
        if (gameDir == null) {
            Assumptions.abort("no " + TestEnv.BASELINE
                    + " client.txt found (set -Dloontail.gameDir or install the version)");
        }
        VersionProfile profile = new Profile_1_20_2();
        MappingProvider.Loaded loaded =
                MappingProvider.load(gameDir, TestEnv.BASELINE, profile.mappedClasses());
        if (!loaded.usable()) {
            Assumptions.abort("mappings unavailable for " + TestEnv.BASELINE);
        }
        LoaderNaming mappings = loaded.table();

        List<String> failures = new ArrayList<>();
        for (MemberBinding binding : profile.bindings()) {
            String error = resolveError(mappings, binding);
            if (error != null) {
                failures.add(error);
            }
        }

        if (!failures.isEmpty()) {
            fail("Unresolved bindings on " + TestEnv.BASELINE + " (" + failures.size() + "):\n  "
                    + String.join("\n  ", failures));
        }

        // Each hook kind must have at least one candidate whose class + method resolve.
        Map<HookKind, Boolean> resolvedKind = new EnumMap<>(HookKind.class);
        for (HookSpec hook : profile.hooks()) {
            boolean ok;
            try {
                mappings.runtimeClass(hook.declaringClass());
                mappings.runtimeMethod(hook.declaringClass(), hook.signature());
                ok = true;
            } catch (IllegalStateException unmapped) {
                ok = false;
            }
            resolvedKind.merge(hook.kind(), ok, (a, b) -> a || b);
        }
        for (HookKind kind : HookKind.values()) {
            assertTrue(Boolean.TRUE.equals(resolvedKind.get(kind)),
                    "at least one hook candidate resolves for " + kind + " on " + TestEnv.BASELINE);
        }
    }

    /** Returns a human-readable error if the binding fails to resolve, else {@code null}. */
    private static String resolveError(LoaderNaming mappings, MemberBinding binding) {
        try {
            switch (binding.kind()) {
                case CLASS, CONSTRUCTOR -> {
                    if (isMojangObfuscated(binding.ownerMojClass())) {
                        mappings.runtimeClass(binding.ownerMojClass());
                    }
                }
                case FIELD -> {
                    mappings.runtimeClass(binding.ownerMojClass());
                    mappings.runtimeField(binding.ownerMojClass(), binding.signature());
                }
                case METHOD -> {
                    mappings.runtimeClass(binding.ownerMojClass());
                    if (binding.mapped()) {
                        mappings.runtimeMethod(binding.ownerMojClass(), binding.signature());
                    }
                    // unmapped (JDK-inherited) methods keep their literal name; class is enough
                }
            }
            return null;
        } catch (IllegalStateException unmapped) {
            return binding.ref() + " [" + binding.group() + "] " + binding.kind() + " "
                    + binding.ownerMojClass() + "#" + binding.signature() + " -> " + unmapped.getMessage();
        }
    }

    /** Only these namespaces are obfuscated by Mojang and therefore expected in client.txt. */
    private static boolean isMojangObfuscated(String mojClass) {
        return mojClass.startsWith("net.minecraft.") || mojClass.startsWith("com.mojang.blaze3d.");
    }
}
