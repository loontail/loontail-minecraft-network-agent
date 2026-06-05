package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.test.Assert;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Static self-consistency of <em>every</em> registered {@link VersionProfile}, not just the modern
 * base ({@link ProfileConsistencyTest} covers that one). Each version window composes its binding
 * table and hook list from inherited and overridden fragments; this catches the mistakes that split
 * makes possible — a duplicate or malformed binding in a fragment, an input fragment that forgot a
 * {@link HookKind}, a {@code mappedClasses()} that no longer covers an owner, a binding left in an
 * unclaimed feature group, or a profile that dropped a non-pose CORE essential the overlay needs to
 * draw at all.
 */
public final class AllProfilesConsistencyTest {

    /** CORE members the overlay genuinely cannot draw without, on any version (pose excluded — the
     *  2D-pose era drops it and the bridge no-ops the layer). Must be present and CORE everywhere. */
    private static final MemberRef[] DRAW_ESSENTIALS = {
            MemberRef.MINECRAFT_GET_INSTANCE, MemberRef.MINECRAFT_FONT,
            MemberRef.GUI_FILL, MemberRef.GUI_DRAW_STRING, MemberRef.FONT_WIDTH,
            MemberRef.COMPONENT_LITERAL, MemberRef.SCREEN_WIDTH, MemberRef.SCREEN_HEIGHT,
            MemberRef.TITLE_SCREEN_CLASS, MemberRef.PAUSE_SCREEN_CLASS,
            MemberRef.GUI_ENABLE_SCISSOR, MemberRef.GUI_DISABLE_SCISSOR,
    };

    /**
     * The complete set of refs ever allowed in CORE — the {@code DRAW_ESSENTIALS} plus the
     * client/toast members and the (droppable) pose members. CORE is non-degrading, so this is the
     * upper bound: no profile may mark anything outside this set CORE. Mirrors
     * {@link CoreBindingsAreOnlyOverlayEssentialsTest} (which pins the exact set for ModernProfile);
     * subprofiles may only ever be this set or a subset of it (the 2D-pose era drops the 4 pose refs).
     */
    private static final EnumSet<MemberRef> ALLOWED_CORE = EnumSet.of(
            MemberRef.MINECRAFT_GET_INSTANCE, MemberRef.MINECRAFT_FONT,
            MemberRef.GUI_FILL, MemberRef.GUI_DRAW_STRING, MemberRef.FONT_WIDTH,
            MemberRef.COMPONENT_LITERAL, MemberRef.SCREEN_WIDTH, MemberRef.SCREEN_HEIGHT,
            MemberRef.TITLE_SCREEN_CLASS, MemberRef.PAUSE_SCREEN_CLASS,
            MemberRef.GUI_ENABLE_SCISSOR, MemberRef.GUI_DISABLE_SCISSOR,
            MemberRef.MINECRAFT_EXECUTE, MemberRef.MINECRAFT_TOAST_MANAGER,
            MemberRef.TOAST_ADD, MemberRef.TOAST_ID_PERIODIC,
            MemberRef.GUI_POSE, MemberRef.POSE_PUSH, MemberRef.POSE_POP, MemberRef.POSE_TRANSLATE);

    public static void run() {
        List<VersionProfile> profiles = VersionProfiles.all();
        Assert.isTrue(!profiles.isEmpty(), "profiles are registered");
        for (VersionProfile profile : profiles) {
            check(profile);
        }
    }

    private static void check(VersionProfile profile) {
        String id = profile.id();
        List<MemberBinding> bindings = profile.bindings();
        Assert.isTrue(!bindings.isEmpty(), id + " has bindings");

        EnumSet<FeatureGroup> claimed = EnumSet.of(FeatureGroup.CORE);
        for (Capability capability : Capability.values()) {
            claimed.add(capability.requiredGroup());
        }

        EnumSet<MemberRef> seen = EnumSet.noneOf(MemberRef.class);
        EnumSet<MemberRef> core = EnumSet.noneOf(MemberRef.class);
        for (MemberBinding binding : bindings) {
            Assert.isFalse(seen.contains(binding.ref()), id + " duplicate binding for " + binding.ref());
            seen.add(binding.ref());
            if (binding.group() == FeatureGroup.CORE) {
                core.add(binding.ref());
            }
            Assert.notNull(binding.group(), id + " " + binding.ref() + " has a feature group");
            Assert.isTrue(claimed.contains(binding.group()),
                    id + " " + binding.ref() + " is in unclaimed group " + binding.group());
            Assert.isTrue(binding.ownerMojClass() != null && !binding.ownerMojClass().isEmpty(),
                    id + " " + binding.ref() + " has an owner class");
            switch (binding.kind()) {
                case METHOD, CONSTRUCTOR -> Assert.isTrue(
                        binding.signature().contains("(") && binding.signature().contains(")"),
                        id + " " + binding.ref() + " method/ctor signature needs parens: " + binding.signature());
                case FIELD -> Assert.isTrue(
                        !binding.signature().isEmpty() && !binding.signature().contains("("),
                        id + " " + binding.ref() + " field signature must be a bare name: " + binding.signature());
                case CLASS -> {
                    // class bindings carry no signature
                }
            }
        }

        for (MemberRef essential : DRAW_ESSENTIALS) {
            Assert.isTrue(core.contains(essential), id + " missing CORE draw essential: " + essential);
        }
        // Upper bound: CORE must not silently grow. A non-degrading binding that drifts disables the
        // whole UI, so nothing outside the documented essentials may be CORE on any profile.
        EnumSet<MemberRef> extraCore = EnumSet.copyOf(core);
        extraCore.removeAll(ALLOWED_CORE);
        Assert.isTrue(extraCore.isEmpty(), id + " has non-essential bindings marked CORE: " + extraCore);

        // Every HookKind must be covered, and hooks must be well-formed.
        List<HookSpec> hooks = profile.hooks();
        Assert.isTrue(!hooks.isEmpty(), id + " has hooks");
        EnumSet<HookKind> covered = EnumSet.noneOf(HookKind.class);
        for (HookSpec hook : hooks) {
            Assert.notNull(hook.kind(), id + " hook has a kind");
            Assert.isTrue(hook.instrumentClass() != null && !hook.instrumentClass().isEmpty(),
                    id + " hook has an instrument class");
            Assert.isTrue(hook.declaringClass() != null && !hook.declaringClass().isEmpty(),
                    id + " hook has a declaring class");
            Assert.isTrue(hook.signature().contains("(") && hook.signature().contains(")"),
                    id + " hook signature needs parens: " + hook.signature());
            covered.add(hook.kind());
        }
        for (HookKind kind : HookKind.values()) {
            Assert.isTrue(covered.contains(kind), id + " hook kind not covered: " + kind);
        }

        // mappedClasses() must include every method/field owner and every hook declaring class.
        Set<String> mapped = profile.mappedClasses();
        for (MemberBinding binding : bindings) {
            if (binding.kind() == MemberKind.METHOD || binding.kind() == MemberKind.FIELD) {
                Assert.isTrue(mapped.contains(binding.ownerMojClass()),
                        id + " mappedClasses() missing member owner " + binding.ownerMojClass());
            }
        }
        for (HookSpec hook : hooks) {
            Assert.isTrue(mapped.contains(hook.declaringClass()),
                    id + " mappedClasses() missing hook declaring class " + hook.declaringClass());
        }
    }
}
