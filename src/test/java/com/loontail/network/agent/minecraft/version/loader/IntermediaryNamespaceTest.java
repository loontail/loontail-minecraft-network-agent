package com.loontail.network.agent.minecraft.version.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.loontail.network.agent.minecraft.MappingProvider;
import com.loontail.network.agent.minecraft.MappingTable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Drives {@link IntermediaryNamespace} with a real {@code client.txt}-parsed {@link MappingTable} (the
 * Mojmap&rarr;official leg) and a fake {@link IntermediaryResolver} standing in for FabricLoader (the
 * official&rarr;intermediary leg). The fake mirrors the real resolver: it maps only exact keys and echoes
 * the input on a miss. So a binding resolves end-to-end only when the reconstructed official method
 * descriptor matches byte-for-byte — which makes this an executable spec for the descriptor reconstruction.
 */
class IntermediaryNamespaceTest {

    private static final String MINECRAFT = "net.minecraft.client.Minecraft";
    private static final String GUI_GRAPHICS = "net.minecraft.client.gui.GuiGraphics";
    private static final String FONT = "net.minecraft.client.gui.Font";

    /** A class header for each type, plus members exercising primitive, object and array descriptors. */
    private static final String CLIENT_TXT = """
            net.minecraft.client.Minecraft -> abc:
                net.minecraft.client.gui.Font font -> e
                net.minecraft.client.Minecraft getInstance() -> Q
            net.minecraft.client.gui.GuiGraphics -> dng:
                123:130:void fill(int,int,int,int,int) -> m
                void drawString(net.minecraft.client.gui.Font,java.lang.String,int,int,int,boolean) -> b
            net.minecraft.client.gui.Font -> fab:
                int width(java.lang.String) -> w
            """;

    @Test
    void resolvesClassesMethodsAndFieldsThroughBothLegs() throws IOException {
        withTable(table -> {
            FakeResolver fake = new FakeResolver();
            fake.classes.put("dng", "net.minecraft.class_332");
            fake.classes.put("abc", "net.minecraft.class_310");
            // Methods are keyed by the FULL official descriptor — params plus return type.
            fake.methods.put("dng|m|(IIIII)V", "method_1234");
            fake.methods.put("dng|b|(Lfab;Ljava/lang/String;IIIZ)V", "method_5678");
            fake.methods.put("abc|Q|()Labc;", "method_9999");
            fake.fields.put("abc|e", "field_4242");
            IntermediaryNamespace ns = new IntermediaryNamespace(table, fake);

            assertEquals("net.minecraft.class_332", ns.runtimeClass(GUI_GRAPHICS), "class via both legs");
            assertEquals("method_1234", ns.runtimeMethod(GUI_GRAPHICS, "fill(int,int,int,int,int)"),
                    "primitive-only method");
            assertEquals("method_5678", ns.runtimeMethod(GUI_GRAPHICS,
                    "drawString(net.minecraft.client.gui.Font,java.lang.String,int,int,int,boolean)"),
                    "object/primitive method resolved via its reconstructed descriptor");
            assertEquals("method_9999", ns.runtimeMethod(MINECRAFT, "getInstance()"),
                    "object-return method");
            assertEquals("field_4242", ns.runtimeField(MINECRAFT, "font"), "field via name-only match");

            // The official method descriptor was reconstructed exactly (object params -> official
            // internal names, primitives mapped, return type appended) for each shape.
            assertEquals("(IIIII)V", fake.descriptorByName.get("m"), "primitive params, void return");
            assertEquals("(Lfab;Ljava/lang/String;IIIZ)V", fake.descriptorByName.get("b"),
                    "object + primitive params, void return");
            assertEquals("()Labc;", fake.descriptorByName.get("Q"), "no params, object return");
            assertNull(fake.lastFieldDescriptor, "fields are matched by name with a null descriptor");
        });
    }

    @Test
    void unmappedNamesAndUnreadyResolverThrow() throws IOException {
        withTable(table -> {
            FakeResolver fake = new FakeResolver(); // empty: every official name is echoed
            IntermediaryNamespace ns = new IntermediaryNamespace(table, fake);

            // A class the resolver echoes is accepted as identity-mapped: Fabric leaves some
            // net.minecraft.* classes unobfuscated, so an unchanged class name is a valid mapping.
            assertEquals("fab", ns.runtimeClass(FONT),
                    "an echoed (identity) class is accepted, not rejected");
            // Methods and fields are always renamed by the intermediary, so an echoed member name still
            // signals unmapped and throws — never silently mis-resolved.
            assertThrows(IllegalStateException.class, () -> ns.runtimeField(MINECRAFT, "font"),
                    "intermediary miss on a known field throws");
            assertThrows(IllegalStateException.class, () -> ns.runtimeMethod(MINECRAFT, "getInstance()"),
                    "intermediary miss on a known method throws");

            // A non-Minecraft name fails the official leg first (so the caller falls back to the real name).
            assertThrows(IllegalStateException.class, () -> ns.runtimeClass("net.minecraft.Nope"),
                    "unmapped Mojmap class throws from the official leg");

            // An unready loader resolver surfaces distinctly so the transformer retries instead of
            // memoizing an empty hook set.
            IntermediaryNamespace unready = new IntermediaryNamespace(table, new NotReadyResolver());
            assertThrows(MappingResolverNotReadyException.class, () -> unready.runtimeClass(MINECRAFT),
                    "an unready resolver propagates NotReady, not IllegalStateException");
        });
    }

    // --- fixtures ---------------------------------------------------------

    private interface TableTest {
        void run(MappingTable table);
    }

    private static void withTable(TableTest test) throws IOException {
        Path root = Files.createTempDirectory("loontail-intermediary");
        try {
            Path versionDir = root.resolve("versions").resolve("1.21.4");
            Files.createDirectories(versionDir);
            Files.writeString(versionDir.resolve("client.txt"), CLIENT_TXT, StandardCharsets.UTF_8);
            MappingProvider.Loaded loaded = MappingProvider.load(root, "1.21.4",
                    Set.of(MINECRAFT, GUI_GRAPHICS, FONT));
            test.run((MappingTable) loaded.table());
        } finally {
            deleteRecursively(root);
        }
    }

    /** Mirrors Fabric's MappingResolver: exact-key maps, echo-the-input on a miss, "official" in. */
    private static final class FakeResolver implements IntermediaryResolver {
        final Map<String, String> classes = new HashMap<>();
        final Map<String, String> methods = new HashMap<>();
        final Map<String, String> fields = new HashMap<>();
        final Map<String, String> descriptorByName = new HashMap<>();
        String lastFieldDescriptor = "<unset>";

        @Override
        public String mapClassName(String namespace, String className) {
            assertEquals("official", namespace, "source namespace is official");
            return classes.getOrDefault(className, className);
        }

        @Override
        public String mapMethodName(String namespace, String owner, String name, String descriptor) {
            descriptorByName.put(name, descriptor);
            return methods.getOrDefault(owner + "|" + name + "|" + descriptor, name);
        }

        @Override
        public String mapFieldName(String namespace, String owner, String name, String descriptor) {
            lastFieldDescriptor = descriptor;
            return fields.getOrDefault(owner + "|" + name, name);
        }
    }

    private static final class NotReadyResolver implements IntermediaryResolver {
        @Override
        public String mapClassName(String namespace, String className) {
            throw new MappingResolverNotReadyException("not ready");
        }

        @Override
        public String mapMethodName(String namespace, String owner, String name, String descriptor) {
            throw new MappingResolverNotReadyException("not ready");
        }

        @Override
        public String mapFieldName(String namespace, String owner, String name, String descriptor) {
            throw new MappingResolverNotReadyException("not ready");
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
