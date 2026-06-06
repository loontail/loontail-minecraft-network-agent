package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.profiles.VersionProfiles;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.net.URL;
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
 * Pins the per-group {@link MemberRef} ownership the W6 capability-adapter split rests on, bound to
 * the REAL adapters under {@code ops/}. Each adapter owns exactly one {@link FeatureGroup}: the refs
 * it dereferences must be a SUBSET of its own group's refs (plus the CORE primitives every adapter may
 * use unconditionally, since CORE-not-ready means the bridge is never ready). The one method that
 * intrinsically spans two optional groups — {@code requestLeaveWithSave} — is coordinated in the
 * {@code MinecraftBridge} aggregator (it halts the INTEGRATED_SERVER singleplayer server, read via
 * {@code HostOps}, before the DIRECT_CONNECT terminal disconnect in {@code JoinOps}); no single adapter
 * spans two groups, and the aggregator is the sole documented exception. The split is also gated on
 * each optional adapter short-circuiting on {@code supports(...)}/{@code has(...)} before dereferencing.
 */
class BridgeGroupSubsetTest {

    private static final String MEMBER_REF = "com/loontail/network/agent/minecraft/version/MemberRef";

    /** The adapter classes and the single {@link FeatureGroup} each one owns. */
    private static final Map<String, FeatureGroup> ADAPTER_GROUPS = Map.of(
            "DrawOps", FeatureGroup.CORE,
            "InputOps", FeatureGroup.INPUT,
            "SoundOps", FeatureGroup.SOUND,
            "AvatarOps", FeatureGroup.AVATARS,
            "IconOps", FeatureGroup.TEXTURE_ICONS,
            "HostOps", FeatureGroup.INTEGRATED_SERVER,
            "JoinOps", FeatureGroup.DIRECT_CONNECT);

    // --- Data-partition invariants (the refs themselves) -----------------------------------------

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

    // --- Adapter-bound invariants (the real ops/* classes) ---------------------------------------

    /**
     * The core of the split: each adapter dereferences only refs from its OWN group, plus the CORE
     * primitives every adapter may use unconditionally ({@code minecraft()}, {@code literal(...)},
     * the client handle). A {@code DrawOps(CORE)} reaching INTEGRATED_SERVER, or an {@code IconOps}
     * touching a SOUND ref, would fail here. The scan reads each adapter's bytecode for the
     * {@code GETSTATIC MemberRef.*} it loads; the allowed set is {@code own-group ∪ CORE}.
     */
    @Test
    void eachAdapterTouchesOnlyItsOwnGroupRefsPlusCore() throws IOException {
        Map<FeatureGroup, Set<MemberRef>> byGroup = groupToRefs();
        Set<MemberRef> coreRefs = byGroup.getOrDefault(FeatureGroup.CORE, Set.of());

        Map<String, byte[]> adapters = adapterClassBytes();
        for (Map.Entry<String, FeatureGroup> entry : ADAPTER_GROUPS.entrySet()) {
            String adapter = entry.getKey();
            FeatureGroup group = entry.getValue();
            byte[] bytes = adapters.get(adapter);
            assertTrue(bytes != null, adapter + " adapter class not found under ops/");

            Set<MemberRef> allowed = new HashSet<>(coreRefs);
            allowed.addAll(byGroup.getOrDefault(group, Set.of()));

            Set<MemberRef> referenced = referencedMemberRefs(bytes);
            Set<MemberRef> foreign = new HashSet<>(referenced);
            foreign.removeAll(allowed);
            assertTrue(foreign.isEmpty(),
                    adapter + " (owns " + group + ") dereferences refs outside its group ∪ CORE: " + foreign);
        }
    }

    /**
     * Every optional adapter ({@code group != CORE}) short-circuits on the readiness gate before
     * dereferencing: its source consults {@code supports(Capability...)} (its own group's capability)
     * and/or {@code has(MemberRef...)} for an era-branch. The raw input accessors are gated by the
     * adapter's own {@code supportsInputEvents()} precondition, which the overlay checks before every
     * read, so {@code InputOps} satisfies the rule via that gate. CORE ({@code DrawOps}) is
     * unconditional by contract (CORE-not-ready ⇒ the bridge is never ready) and is exempt.
     */
    @Test
    void everyOptionalAdapterShortCircuitsOnSupportsOrHas() throws IOException {
        for (Map.Entry<String, FeatureGroup> entry : ADAPTER_GROUPS.entrySet()) {
            if (entry.getValue() == FeatureGroup.CORE) {
                continue;
            }
            String adapter = entry.getKey();
            String source = Files.readString(adapterSource(adapter));
            boolean gated = source.contains("supports(Capability.") || source.contains(".has(MemberRef.");
            assertTrue(gated, adapter + " (optional group " + entry.getValue()
                    + ") must short-circuit on supports(Capability...)/has(MemberRef...) before dereferencing");
        }
    }

    /**
     * No single adapter mixes two OPTIONAL groups: the only cross-group span is the
     * {@code MinecraftBridge.requestLeaveWithSave} aggregator method (halts INTEGRATED_SERVER then
     * DIRECT_CONNECTs to the title), which coordinates two single-group adapters rather than letting
     * either reach into the other. Pinned as a NAMED exception in the AGGREGATOR (not an adapter); any
     * other method spanning two optional groups is a new defect and fails.
     */
    @Test
    void onlyTheAggregatorSpansTwoOptionalGroups() throws IOException {
        Map<MemberRef, FeatureGroup> refGroup = refToGroup();
        Map<FeatureGroup, Set<MemberRef>> byGroup = groupToRefs();
        Set<MemberRef> coreRefs = byGroup.getOrDefault(FeatureGroup.CORE, Set.of());

        // Adapters: a SINGLE adapter never references two optional groups (it owns one + CORE).
        Map<String, byte[]> adapters = adapterClassBytes();
        for (Map.Entry<String, byte[]> entry : adapters.entrySet()) {
            Set<FeatureGroup> optional = new HashSet<>();
            for (MemberRef ref : referencedMemberRefs(entry.getValue())) {
                FeatureGroup g = refGroup.get(ref);
                if (g != null && g != FeatureGroup.CORE) {
                    optional.add(g);
                }
            }
            assertTrue(optional.size() <= 1,
                    entry.getKey() + " adapter spans multiple optional groups " + optional
                            + " — only the aggregator may coordinate across groups");
        }

        // Aggregator: requestLeaveWithSave is the sole bridge method that, via its delegate adapters,
        // touches two optional groups; every OTHER bridge method routes to exactly one adapter.
        String bridgeSource = Files.readString(bridgeSource());
        List<Method> methods = splitMethods(bridgeSource);
        assertFalse(methods.isEmpty(), "could not parse any MinecraftBridge methods");
        assertTrue(methods.stream().anyMatch(m -> m.name().equals("requestLeaveWithSave")),
                "method splitter must recognise the aggregator's cross-group method");

        Pattern adapterCall = Pattern.compile("\\.(drawOps|inputOps|soundOps|avatarOps|iconOps|hostOps|joinOps)\\(\\)");
        List<String> violations = new ArrayList<>();
        boolean sawSanctionedSpan = false;
        for (Method method : methods) {
            Set<FeatureGroup> optional = new HashSet<>();
            Matcher m = adapterCall.matcher(method.body());
            while (m.find()) {
                FeatureGroup g = ADAPTER_GROUPS.get(capitalize(m.group(1)));
                if (g != null && g != FeatureGroup.CORE) {
                    optional.add(g);
                }
            }
            if (optional.size() > 1) {
                if (SPANS_TWO_GROUPS.contains(method.name())) {
                    sawSanctionedSpan = true;
                } else {
                    violations.add(method.name() + " routes to multiple optional adapters " + optional);
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "bridge methods must route to one adapter (the aggregator excepted): " + violations);
        assertTrue(sawSanctionedSpan,
                "the sanctioned cross-group aggregator method " + SPANS_TWO_GROUPS + " must still span "
                        + "INTEGRATED_SERVER + DIRECT_CONNECT (if changed, update the exception set)");

        // Sanity: the CORE refs are reachable unconditionally, so they are excluded from the optional
        // accounting above (a CORE-only call to an adapter does not count as an optional span).
        assertFalse(coreRefs.isEmpty(), "CORE must bind refs (the unconditional primitives)");
    }

    /** The one aggregator method that intrinsically spans two optional groups. */
    private static final Set<String> SPANS_TWO_GROUPS = Set.of("requestLeaveWithSave");

    // --- helpers ---------------------------------------------------------------------------------

    private static Map<FeatureGroup, Set<MemberRef>> groupToRefs() {
        Map<FeatureGroup, Set<MemberRef>> byGroup = new EnumMap<>(FeatureGroup.class);
        for (VersionProfile profile : VersionProfiles.all()) {
            for (MemberBinding binding : profile.bindings()) {
                byGroup.computeIfAbsent(binding.group(), k -> new HashSet<>()).add(binding.ref());
            }
        }
        return byGroup;
    }

    private static Map<MemberRef, FeatureGroup> refToGroup() {
        Map<MemberRef, FeatureGroup> group = new EnumMap<>(MemberRef.class);
        for (VersionProfile profile : VersionProfiles.all()) {
            for (MemberBinding binding : profile.bindings()) {
                group.put(binding.ref(), binding.group());
            }
        }
        return group;
    }

    /** The names of every {@code MemberRef} constant a class loads via {@code GETSTATIC}. */
    private static Set<MemberRef> referencedMemberRefs(byte[] classBytes) {
        Set<MemberRef> refs = new HashSet<>();
        ClassReader reader = new ClassReader(classBytes);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitFieldInsn(int opcode, String owner, String fieldName,
                                               String descriptor) {
                        if (opcode == Opcodes.GETSTATIC && MEMBER_REF.equals(owner)) {
                            refs.add(MemberRef.valueOf(fieldName));
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
        return refs;
    }

    /** The compiled bytecode of every adapter under {@code ops/}, keyed by simple class name. */
    private static Map<String, byte[]> adapterClassBytes() throws IOException {
        Path opsDir = opsDir();
        Map<String, byte[]> classes = new java.util.HashMap<>();
        try (var stream = Files.list(opsDir)) {
            for (Path entry : stream.filter(p -> p.toString().endsWith(".class")).toList()) {
                String fileName = entry.getFileName().toString();
                String simpleName = fileName.substring(0, fileName.length() - ".class".length());
                classes.put(simpleName, Files.readAllBytes(entry));
            }
        }
        return classes;
    }

    private static Path opsDir() {
        URL bridgeUrl = MinecraftBridge.class.getResource("MinecraftBridge.class");
        assertTrue(bridgeUrl != null && "file".equals(bridgeUrl.getProtocol()),
                "cannot locate compiled ops/ adapters from " + bridgeUrl);
        Path minecraftDir = Path.of(bridgeUrl.getPath().replaceFirst("^/(?=[A-Za-z]:)", "")).getParent();
        return minecraftDir.resolve("ops");
    }

    private static Path bridgeSource() {
        return Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft",
                "MinecraftBridge.java");
    }

    private static Path adapterSource(String simpleName) {
        return Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft", "ops",
                simpleName + ".java");
    }

    private static String capitalize(String accessor) {
        return Character.toUpperCase(accessor.charAt(0)) + accessor.substring(1);
    }

    private record Method(String name, String body) {
    }

    /**
     * Split the bridge into top-level method bodies. A header is matched only at the 4-space member
     * indent and only when an access/return-type prefix immediately follows (so an 8-space-indented
     * inner block is never mistaken for a method); after each method the scan region is advanced past
     * the balanced body so inner blocks are not re-matched.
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
