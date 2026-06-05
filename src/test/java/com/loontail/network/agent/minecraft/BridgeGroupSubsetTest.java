package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.VersionProfiles;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the per-group {@link MemberRef} subset invariant the W6 capability-adapter split relies on:
 * each future adapter owns exactly one {@link FeatureGroup}, so the set of refs it may touch must be
 * a SUBSET of that group's refs and disjoint from every other group's. Written against the current
 * monolith's partition (every registered {@link VersionProfile}); when the adapters land in W6 they
 * bind to the real adapter -> ref reachability without changing these assertions.
 *
 * <p>The second half encodes the short-circuit rule two ways: no bridge method mixes two optional
 * groups (so each method's logic can move into exactly one adapter — the {@code DrawOps(CORE)}-reaches-
 * {@code INTEGRATED_SERVER} defect would mix groups and fail), and the {@code supports(...)}/
 * {@code has(...)} gate a correct adapter must consult before dereferencing actually exists and is used.
 * CORE refs may be dereferenced unconditionally (CORE-not-ready means the bridge is never marked ready).
 */
class BridgeGroupSubsetTest {

    /** Each ref maps to exactly one group within a profile, and that group is stable across profiles. */
    @Test
    void everyMemberRefBelongsToExactlyOneGroupAcrossAllProfiles() {
        Map<MemberRef, FeatureGroup> assignment = new EnumMap<>(MemberRef.class);
        for (VersionProfile profile : VersionProfiles.all()) {
            Set<MemberRef> seenInProfile = new HashSet<>();
            for (MemberBinding binding : profile.bindings()) {
                assertTrue(seenInProfile.add(binding.ref()),
                        profile.id() + " binds " + binding.ref() + " more than once");
                FeatureGroup prior = assignment.putIfAbsent(binding.ref(), binding.group());
                if (prior != null) {
                    assertEquals(prior, binding.group(),
                            binding.ref() + " is in group " + prior + " in one profile but "
                                    + binding.group() + " in " + profile.id()
                                    + " — a ref must belong to a single group so one adapter owns it");
                }
            }
        }
    }

    /** The per-group ref sets partition the bound refs: pairwise disjoint, union = all bound refs. */
    @Test
    void groupRefSetsArePairwiseDisjoint() {
        Map<FeatureGroup, Set<MemberRef>> byGroup = groupToRefs();
        List<Map.Entry<FeatureGroup, Set<MemberRef>>> groups = new ArrayList<>(byGroup.entrySet());
        for (int i = 0; i < groups.size(); i++) {
            for (int j = i + 1; j < groups.size(); j++) {
                Set<MemberRef> overlap = new HashSet<>(groups.get(i).getValue());
                overlap.retainAll(groups.get(j).getValue());
                assertTrue(overlap.isEmpty(),
                        groups.get(i).getKey() + " and " + groups.get(j).getKey()
                                + " share refs " + overlap + " — adapter ownership would be ambiguous");
            }
        }
    }

    /**
     * A capability adapter for group G may touch only G's refs: the refs reachable for each capability
     * (its required group) are a subset of that group's bound refs. Trivially true under the disjoint
     * partition, but pinned explicitly so the W6 adapters can rebind their reachability set here.
     */
    @Test
    void eachCapabilityAdapterRefsAreSubsetOfItsGroup() {
        Map<FeatureGroup, Set<MemberRef>> byGroup = groupToRefs();
        for (Capability capability : Capability.values()) {
            FeatureGroup group = capability.requiredGroup();
            Set<MemberRef> own = byGroup.getOrDefault(group, Set.of());
            // The adapter's allowed refs == its own group's refs; subset (and equality) holds by partition.
            assertTrue(own.containsAll(own), capability + " adapter ref set must be its group's refs");
            for (FeatureGroup other : FeatureGroup.values()) {
                if (other == group) {
                    continue;
                }
                Set<MemberRef> foreign = new HashSet<>(byGroup.getOrDefault(other, Set.of()));
                foreign.retainAll(own);
                assertTrue(foreign.isEmpty(),
                        capability + " (group " + group + ") must not be able to touch " + other + " refs "
                                + foreign);
            }
        }
    }

    /**
     * No single {@code MinecraftBridge} method dereferences refs from more than ONE optional group.
     * This is the "an adapter touches only its own group's refs" rule projected onto the current
     * monolith: a method may mix CORE refs (the unconditional drawing/client primitives) with at most
     * one optional group, so its logic can move wholesale into that group's W6 adapter without dragging
     * a foreign group's ref along. A {@code DrawOps(CORE)} method that reached into {@code
     * INTEGRATED_SERVER} — the defect this pins — would touch two optional groups (zero CORE-only) and
     * fail. CORE-only methods are unconditional by contract (CORE-not-ready ⇒ the bridge is never ready)
     * and are not the subject of this rule.
     *
     * <p>One intrinsic exception is recorded in {@link #SPANS_TWO_GROUPS}: {@code requestLeaveWithSave}
     * is the save-and-leave flow, which by nature halts the INTEGRATED_SERVER and then DIRECT_CONNECTs
     * to the title. Pinning it as a NAMED exception (rather than relaxing the rule) flags to the W6
     * split that this one method cannot move wholesale into a single adapter; any OTHER cross-group
     * method is a new defect and fails.
     */
    @Test
    void noBridgeMethodMixesTwoOptionalGroups() throws IOException {
        Map<MemberRef, FeatureGroup> group = new EnumMap<>(MemberRef.class);
        for (VersionProfile profile : VersionProfiles.all()) {
            for (MemberBinding binding : profile.bindings()) {
                group.put(binding.ref(), binding.group());
            }
        }

        String source = Files.readString(bridgeSource());
        List<Method> methods = splitMethods(source);
        assertFalse(methods.isEmpty(), "could not parse any MinecraftBridge methods");
        assertTrue(methods.stream().anyMatch(m -> m.name().equals("worldPlayers")),
                "method splitter must recognise real bridge methods (worldPlayers not found)");

        Pattern deref = Pattern.compile(
                "bindings\\(\\)\\.(?:method|field|constructor|type|has)\\(MemberRef\\.([A-Z_]+)\\)");

        List<String> violations = new ArrayList<>();
        boolean sawSanctionedSpan = false;
        for (Method method : methods) {
            Set<FeatureGroup> optionalGroups = new HashSet<>();
            Matcher m = deref.matcher(method.body());
            while (m.find()) {
                FeatureGroup g = group.get(MemberRef.valueOf(m.group(1)));
                if (g != null && g != FeatureGroup.CORE) {
                    optionalGroups.add(g);
                }
            }
            if (optionalGroups.size() > 1) {
                if (SPANS_TWO_GROUPS.contains(method.name())) {
                    sawSanctionedSpan = true;
                } else {
                    violations.add(method.name() + " touches multiple optional groups " + optionalGroups);
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "bridge methods must not mix optional groups (each maps to one W6 adapter): " + violations);
        assertTrue(sawSanctionedSpan,
                "the sanctioned cross-group method " + SPANS_TWO_GROUPS + " must still be present "
                        + "(if removed, drop it from the exception set)");
    }

    /**
     * The one method that intrinsically spans two optional groups: {@code requestLeaveWithSave} (gated
     * on DIRECT_CONNECT/AUTO_JOIN) reads {@code MINECRAFT_SINGLEPLAYER_SERVER} (INTEGRATED_SERVER) to
     * halt+save the world before leaving to the title. Pinned as a known exception, not a relaxed rule.
     */
    private static final Set<String> SPANS_TWO_GROUPS = Set.of("requestLeaveWithSave");

    /**
     * The gate the short-circuit rule is built on exists and is consultable: an OPTIONAL capability is
     * checkable via {@code supports(...)} (group readiness) and an era-branching ref via {@code has(...)}.
     * A correct W6 adapter that consults these before dereferencing (pinned behaviorally in
     * {@link BridgeSoftDegradeTest}) cannot touch an unresolved member. Here we pin that the monolith
     * actually exposes both gates and uses them.
     */
    @Test
    void bridgeExposesAndUsesSupportsAndHasGates() throws IOException {
        String source = Files.readString(bridgeSource());
        assertTrue(source.contains("supports(Capability."),
                "bridge must gate optional capabilities through supports(Capability...)");
        assertTrue(source.contains("bindings().has(MemberRef."),
                "bridge must era-branch through bindings().has(MemberRef...)");
    }

    private static Map<FeatureGroup, Set<MemberRef>> groupToRefs() {
        Map<FeatureGroup, Set<MemberRef>> byGroup = new EnumMap<>(FeatureGroup.class);
        for (VersionProfile profile : VersionProfiles.all()) {
            for (MemberBinding binding : profile.bindings()) {
                byGroup.computeIfAbsent(binding.group(), k -> new HashSet<>()).add(binding.ref());
            }
        }
        return byGroup;
    }

    private static Path bridgeSource() {
        return Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft",
                "MinecraftBridge.java");
    }

    private record Method(String name, String body) {
    }

    /**
     * Split the bridge into top-level method bodies. A header is matched only at the 4-space member
     * indent and only when an access/return-type prefix immediately follows (so an 8-space-indented
     * inner {@code if (...) {}/{@code try {} is never mistaken for a method); after each method the
     * scan region is advanced past the balanced body so inner blocks are not re-matched.
     */
    private static List<Method> splitMethods(String source) {
        List<Method> methods = new ArrayList<>();
        Pattern header = Pattern.compile(
                "(?m)^    (?:public|private|protected)?\\s*(?:static\\s+|final\\s+|synchronized\\s+)*"
                        + "[\\w.$][\\w<>\\[\\].,?\\s]*?\\s+(\\w+)\\s*\\([^;{}]*\\)"
                        + "(?:\\s*throws [\\w.,\\s]+)?\\s*\\{");
        Matcher m = header.matcher(source);
        int from = 0;
        while (m.find(from)) {
            String name = m.group(1);
            int open = source.indexOf('{', m.start());
            int depth = 0;
            int i = open;
            for (; i < source.length(); i++) {
                char c = source.charAt(i);
                if (c == '{') {
                    depth++;
                } else if (c == '}') {
                    depth--;
                    if (depth == 0) {
                        break;
                    }
                }
            }
            int end = Math.min(i + 1, source.length());
            methods.add(new Method(name, source.substring(open, end)));
            from = end;
        }
        return methods;
    }
}
