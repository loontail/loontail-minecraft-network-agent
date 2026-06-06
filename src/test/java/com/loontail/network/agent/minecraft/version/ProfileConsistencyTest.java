package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.minecraft.version.profiles.Profile_1_20_2;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Static self-consistency of the modern profile — no Minecraft and no mappings
 * needed. Catches the classic mistakes: a duplicate or malformed binding, a missing
 * CORE essential, an uncovered input hook, or a {@code mappedClasses()} that forgot
 * a method/field owner.
 */
class ProfileConsistencyTest {

    @Test
    void modernProfileIsSelfConsistent() {
        VersionProfile profile = new Profile_1_20_2();
        List<MemberBinding> bindings = profile.bindings();
        assertTrue(!bindings.isEmpty(), "modern profile has bindings");

        // Every MemberRef is bound at most once, and each binding is well-formed.
        EnumSet<MemberRef> seen = EnumSet.noneOf(MemberRef.class);
        Map<MemberRef, FeatureGroup> groupOf = new EnumMap<>(MemberRef.class);
        for (MemberBinding binding : bindings) {
            assertFalse(seen.contains(binding.ref()), "duplicate binding for " + binding.ref());
            seen.add(binding.ref());
            groupOf.put(binding.ref(), binding.group());

            assertNotNull(binding.group(), binding.ref() + " has a feature group");
            assertNotNull(binding.kind(), binding.ref() + " has a kind");
            assertTrue(binding.ownerMojClass() != null && !binding.ownerMojClass().isEmpty(),
                    binding.ref() + " has an owner class");

            switch (binding.kind()) {
                case METHOD, CONSTRUCTOR -> assertTrue(
                        binding.signature().contains("(") && binding.signature().contains(")"),
                        binding.ref() + " method/ctor signature must have parens: " + binding.signature());
                case FIELD -> assertTrue(
                        !binding.signature().isEmpty() && !binding.signature().contains("("),
                        binding.ref() + " field signature must be a bare name: " + binding.signature());
                case CLASS -> {
                    // class bindings carry no signature
                }
            }
        }

        // The overlay cannot run without these — they must be present and mandatory (CORE).
        MemberRef[] coreEssentials = {
                MemberRef.MINECRAFT_GET_INSTANCE, MemberRef.MINECRAFT_FONT,
                MemberRef.GUI_FILL, MemberRef.GUI_DRAW_STRING, MemberRef.FONT_WIDTH,
                MemberRef.COMPONENT_LITERAL, MemberRef.SCREEN_WIDTH, MemberRef.SCREEN_HEIGHT,
                MemberRef.TITLE_SCREEN_CLASS, MemberRef.PAUSE_SCREEN_CLASS,
                MemberRef.GUI_ENABLE_SCISSOR, MemberRef.GUI_DISABLE_SCISSOR,
                MemberRef.GUI_POSE, MemberRef.POSE_PUSH, MemberRef.POSE_POP, MemberRef.POSE_TRANSLATE,
        };
        for (MemberRef ref : coreEssentials) {
            assertTrue(groupOf.containsKey(ref), "essential bound: " + ref);
            assertEquals(FeatureGroup.CORE, groupOf.get(ref), ref + " must be in CORE");
        }

        // Hooks: well-formed, and every HookKind is covered by at least one spec.
        List<HookSpec> hooks = profile.hooks();
        assertTrue(!hooks.isEmpty(), "modern profile has hooks");
        EnumSet<HookKind> coveredKinds = EnumSet.noneOf(HookKind.class);
        for (HookSpec hook : hooks) {
            assertNotNull(hook.kind(), "hook has a kind");
            assertTrue(hook.instrumentClass() != null && !hook.instrumentClass().isEmpty(),
                    "hook has an instrument class");
            assertTrue(hook.declaringClass() != null && !hook.declaringClass().isEmpty(),
                    "hook has a declaring class");
            assertTrue(hook.signature().contains("(") && hook.signature().contains(")"),
                    "hook signature has parens: " + hook.signature());
            coveredKinds.add(hook.kind());
        }
        for (HookKind kind : HookKind.values()) {
            assertTrue(coveredKinds.contains(kind), "hook kind covered by a spec: " + kind);
        }

        // mappedClasses() must include every method/field owner and every hook declaring class.
        Set<String> mappedClasses = profile.mappedClasses();
        for (MemberBinding binding : bindings) {
            if (binding.kind() == MemberKind.METHOD || binding.kind() == MemberKind.FIELD) {
                assertTrue(mappedClasses.contains(binding.ownerMojClass()),
                        "mappedClasses() includes member owner " + binding.ownerMojClass());
            }
        }
        for (HookSpec hook : hooks) {
            assertTrue(mappedClasses.contains(hook.declaringClass()),
                    "mappedClasses() includes hook declaring class " + hook.declaringClass());
        }
    }
}
