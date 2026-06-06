package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Pins the W4-T11 resolver-field symmetry (ADR-0019 / audit mc-resolver#44): {@code resolveField}
 * now honors {@code binding.mapped()} exactly as {@code resolveMethod} does — a mapped field is
 * translated through the {@link MappingTable}, an {@link MemberBinding#unmappedField} keeps its
 * literal name (no table lookup). Driven against a real fixture class plus a synthetic client.txt
 * built through {@link MappingProvider#load}, so the obfuscated branch resolves to a member whose
 * real name differs from its Mojmap name.
 */
final class MemberResolverFieldTest {

    /** A real class whose two fields stand in for an "obfuscated" and an unobfuscated member. */
    @SuppressWarnings("unused")
    static final class Fixture {
        int obfFieldName;
        int literalFieldName;
    }

    private static final String FIXTURE = Fixture.class.getName();

    // Header maps the class to itself (so it loads by its real name); the field line maps the
    // Mojmap name `mojFieldName` to the fixture's real field `obfFieldName`.
    private static final String CLIENT_TXT =
            FIXTURE + " -> " + FIXTURE + ":\n"
                    + "    int mojFieldName -> obfFieldName\n";

    @Test
    void mappedFieldResolvesThroughTheTableUnmappedKeepsItsLiteralName() throws Exception {
        Path root = Files.createTempDirectory("loontail-resolver-field");
        try {
            Path versionDir = root.resolve("versions").resolve("1.21.4");
            Files.createDirectories(versionDir);
            Files.writeString(versionDir.resolve("client.txt"), CLIENT_TXT, StandardCharsets.UTF_8);

            MappingProvider.Loaded loaded = MappingProvider.load(root, "1.21.4", java.util.Set.of(FIXTURE));
            LoaderNaming table = loaded.table();

            // Sanity: the table really maps the Mojmap field name to the fixture's real field.
            assertEquals("obfFieldName", table.runtimeField(FIXTURE, "mojFieldName"),
                    "the synthetic table maps mojFieldName -> obfFieldName");

            VersionProfile profile = new FieldProfile();
            MinecraftBindings bindings =
                    MemberResolver.resolve(profile, table, Fixture.class.getClassLoader());

            Field mapped = bindings.field(MemberRef.MINECRAFT_FONT);
            assertEquals("obfFieldName", mapped.getName(),
                    "a mapped field binding resolves through the table to the obfuscated name");

            Field unmapped = bindings.field(MemberRef.MINECRAFT_LEVEL);
            assertEquals("literalFieldName", unmapped.getName(),
                    "an unmappedField binding resolves to its literal name, never the table");
            assertSame(Fixture.class, unmapped.getDeclaringClass(),
                    "the unmapped field is found on the fixture by its literal name");
        } finally {
            deleteRecursively(root);
        }
    }

    /** A minimal CORE-only profile with one mapped field and one unmapped field on the fixture. */
    private static final class FieldProfile implements VersionProfile {
        @Override
        public String id() {
            return "test-field-profile";
        }

        @Override
        public boolean supports(McVersion version) {
            return true;
        }

        @Override
        public List<MemberBinding> bindings() {
            return List.of(
                    MemberBinding.clazz(MemberRef.MINECRAFT_SCREEN, FeatureGroup.CORE, FIXTURE),
                    MemberBinding.field(MemberRef.MINECRAFT_FONT, FeatureGroup.CORE, FIXTURE, "mojFieldName"),
                    MemberBinding.unmappedField(MemberRef.MINECRAFT_LEVEL, FeatureGroup.CORE, FIXTURE,
                            "literalFieldName"));
        }

        @Override
        public List<HookSpec> hooks() {
            return List.of();
        }
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // best-effort cleanup of the temp fixture
                }
            });
        }
    }
}
