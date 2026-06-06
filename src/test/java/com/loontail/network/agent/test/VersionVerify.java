package com.loontail.network.agent.test;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.loontail.network.agent.minecraft.MappingProvider;
import com.loontail.network.agent.minecraft.MappingTable;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.profiles.VersionProfiles;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Offline per-version compatibility report: for each given version, resolves the
 * selected profile's bindings + hooks against that version's real {@code client.txt}
 * (laid out under {@code <gameDir>/versions/<v>/client.txt}) and prints which feature
 * groups would bind — i.e. the predicted capability report — without launching
 * Minecraft. Drives the "support all newer versions" check.
 *
 * <p>It also emits the committed support matrix {@code config/minecraft-versions.json}
 * (pure capability metadata — no mappings, so it is license-safe to commit), turning the
 * "supports 1.20.2+" claim into a regression-protected, diffable fact.
 *
 * <p>Usage: {@code VersionVerify <gameDir> <version> [<version> ...]}
 */
public final class VersionVerify {

    /** One version's resolved capability record, for the matrix + the printed report. */
    private record Row(String id, String profileId, String mappingKind, boolean coreOk,
                       Map<FeatureGroup, String> groups, Map<HookKind, Boolean> hooks) {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            System.out.println("usage: VersionVerify <gameDir> <version> [<version> ...]");
            System.exit(2);
        }
        Path gameDir = Path.of(args[0]);
        List<String> coreOk = new ArrayList<>();
        List<String> coreFail = new ArrayList<>();
        List<String> noMappings = new ArrayList<>();
        List<Row> rows = new ArrayList<>();

        for (int i = 1; i < args.length; i++) {
            String version = args[i];
            VersionProfile profile = VersionProfiles.select(McVersion.parse(version));
            System.out.println("=== " + version + "  (profile: "
                    + (profile == null ? "NONE" : profile.id()) + ") ===");
            if (profile == null) {
                System.out.println("  no profile claims this version");
                System.out.println();
                coreFail.add(version);
                continue;
            }
            MappingProvider.Loaded loaded = MappingProvider.load(gameDir, version, profile.mappedClasses());
            System.out.println("  mapping source: " + loaded.source().describe());
            if (!loaded.usable()) {
                System.out.println("  MAPPINGS UNAVAILABLE -> UI disabled (safe-mode)");
                System.out.println();
                noMappings.add(version);
                continue;
            }
            Row row = report(version, profile, mappingKind(loaded.source()), loaded.table());
            rows.add(row);
            (row.coreOk() ? coreOk : coreFail).add(version);
        }

        System.out.println("================ SUMMARY ================");
        System.out.println("CORE OK (UI runs):   " + coreOk);
        System.out.println("CORE FAIL (UI off):  " + coreFail);
        if (!noMappings.isEmpty()) {
            System.out.println("no mappings:         " + noMappings);
        }

        writeMatrix(gameDir, rows);
    }

    private static Row report(String version, VersionProfile profile, String mappingKind,
                              LoaderNaming mappings) {
        Map<FeatureGroup, Integer> total = new EnumMap<>(FeatureGroup.class);
        Map<FeatureGroup, List<String>> unresolved = new EnumMap<>(FeatureGroup.class);
        for (MemberBinding binding : profile.bindings()) {
            total.merge(binding.group(), 1, Integer::sum);
            String error = resolveError(mappings, binding);
            if (error != null) {
                unresolved.computeIfAbsent(binding.group(), key -> new ArrayList<>()).add(error);
            }
        }

        Map<FeatureGroup, String> groupStatus = new EnumMap<>(FeatureGroup.class);
        for (FeatureGroup group : FeatureGroup.values()) {
            if (!total.containsKey(group)) {
                continue;
            }
            int bad = unresolved.getOrDefault(group, List.of()).size();
            String status = bad == 0 ? "OK(" + total.get(group) + ")"
                    : "DEGRADED(" + bad + "/" + total.get(group) + ")";
            groupStatus.put(group, status);
            System.out.printf("  %-18s %s%n", group, status);
        }

        Map<HookKind, Boolean> hookOk = new EnumMap<>(HookKind.class);
        for (HookSpec hook : profile.hooks()) {
            boolean ok;
            try {
                mappings.runtimeClass(hook.declaringClass());
                mappings.runtimeMethod(hook.declaringClass(), hook.signature());
                ok = true;
            } catch (IllegalStateException unmapped) {
                ok = false;
            }
            hookOk.merge(hook.kind(), ok, (a, b) -> a || b);
        }
        StringBuilder hooks = new StringBuilder("  hooks              ");
        for (HookKind kind : HookKind.values()) {
            hooks.append(kind).append('=').append(hookOk.getOrDefault(kind, false) ? "ok " : "FAIL ");
        }
        System.out.println(hooks.toString().stripTrailing());

        List<String> drift = new ArrayList<>();
        unresolved.values().forEach(drift::addAll);
        if (!drift.isEmpty()) {
            System.out.println("  -- unresolved bindings --");
            for (String line : drift) {
                System.out.println("     " + line);
            }
        }
        boolean coreOk = unresolved.getOrDefault(FeatureGroup.CORE, List.of()).isEmpty();
        System.out.println("  RESULT: CORE " + (coreOk ? "OK -> UI runs" : "FAIL -> UI disabled (safe-mode)"));
        System.out.println();
        return new Row(version, profile.id(), mappingKind, coreOk, groupStatus, hookOk);
    }

    private static String mappingKind(com.loontail.network.agent.minecraft.MappingSource source) {
        if (source instanceof com.loontail.network.agent.minecraft.MappingSource.Obfuscated) {
            return "OBFUSCATED";
        }
        if (source instanceof com.loontail.network.agent.minecraft.MappingSource.IdentityRuntime) {
            return "IDENTITY_RUNTIME";
        }
        return "UNAVAILABLE";
    }

    /** Write the committed support matrix (capability metadata only — never any mappings). */
    private static void writeMatrix(Path gameDir, List<Row> rows) throws IOException {
        rows.sort(Comparator.comparing(row -> McVersion.parse(row.id())));

        JsonObject root = new JsonObject();
        root.addProperty("note", "Generated by VersionVerify (npm run verify:versions). Capability "
                + "metadata only - contains no Mojang mappings. Diff this to catch version drift.");
        root.addProperty("baseline", "1.21.4");
        JsonArray versions = new JsonArray();
        for (Row row : rows) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", row.id());
            entry.addProperty("profileId", row.profileId());
            entry.addProperty("mappingKind", row.mappingKind());
            // Only obfuscated rows are checked against a real Mojang mapping table. Identity-runtime
            // rows (26.x: no client_mappings) resolve every name to itself, so their OK(n) is a
            // tautology, not evidence — record that distinction so the matrix can't overclaim.
            entry.addProperty("verified", "OBFUSCATED".equals(row.mappingKind()));
            entry.addProperty("coreOk", row.coreOk());
            JsonObject groups = new JsonObject();
            for (FeatureGroup group : FeatureGroup.values()) {
                if (row.groups().containsKey(group)) {
                    groups.addProperty(group.name(), row.groups().get(group));
                }
            }
            entry.add("groups", groups);
            JsonObject hooks = new JsonObject();
            for (HookKind kind : HookKind.values()) {
                hooks.addProperty(kind.name(), row.hooks().getOrDefault(kind, false));
            }
            entry.add("hooks", hooks);
            versions.add(entry);
        }
        root.add("versions", versions);

        Path target = matrixPath(gameDir);
        Files.createDirectories(target.getParent());
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(root) + "\n";
        Files.writeString(target, json, StandardCharsets.UTF_8);
        System.out.println("Wrote support matrix: " + target);
    }

    /** {@code <repoRoot>/config/minecraft-versions.json}; repo root from the property, else the gameDir's parent. */
    private static Path matrixPath(Path gameDir) {
        String repoRootProp = System.getProperty("loontail.repoRoot");
        if (repoRootProp != null && !repoRootProp.isBlank()) {
            return Path.of(repoRootProp).resolve("config").resolve("minecraft-versions.json");
        }
        // Fallback: the cache (.mappings) sits directly under the repo root.
        Path repoRoot = gameDir.toAbsolutePath().normalize().getParent();
        Path base = repoRoot != null ? repoRoot : gameDir;
        return base.resolve("config").resolve("minecraft-versions.json");
    }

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
                }
            }
            return null;
        } catch (IllegalStateException unmapped) {
            return binding.ref() + " [" + binding.group() + "] " + binding.kind() + " "
                    + binding.ownerMojClass() + "#" + binding.signature() + " -> " + unmapped.getMessage();
        }
    }

    private static boolean isMojangObfuscated(String mojClass) {
        return mojClass.startsWith("net.minecraft.") || mojClass.startsWith("com.mojang.blaze3d.");
    }
}
