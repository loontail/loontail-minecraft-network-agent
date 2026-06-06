package com.loontail.network.agent.minecraft;

import static org.junit.jupiter.api.Assertions.fail;

import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.profiles.VersionProfiles;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns dead-binding detection into a build gate. The typed facade ({@link MinecraftBridge}
 * plus its per-{@code FeatureGroup} capability adapters under {@code ops/}) is the sole
 * consumer of {@code MemberRef} constants; a ref bound by the profile but never read by the
 * facade is dead weight — and if it is CORE, a future signature drift in that unused member
 * disables the whole UI for nothing. This scans the facade's bytecode for the
 * {@code GETSTATIC MemberRef.*} it references and asserts every bound ref appears, so the
 * version surface cannot silently grow back.
 */
class EveryBindingReachableTest {

    private static final String MEMBER_REF = "com/loontail/network/agent/minecraft/version/MemberRef";

    @Test
    void everyBoundMemberRefIsReadByTheBridgeAndViceVersa() throws IOException {
        // The bridge delegates each call to the adapter that owns the group's refs, so the refs are
        // read across the bridge AND the ops/* adapters; union both to keep the reachability gate true
        // after the capability-adapter split (W6-T05).
        Set<String> referenced = new HashSet<>(referencedMemberRefs(MinecraftBridge.class));
        for (byte[] adapter : opsAdapterClassBytes()) {
            referenced.addAll(referencedMemberRefs(adapter));
        }

        // Union the bindings of EVERY registered profile, not just Profile_1_20_2: the new-era refs
        // (RenderPipeline blit, async skin, NameAndId) are bound only in subprofiles — and a
        // subprofile is exactly where a dead binding could silently grow back as versions are added.
        Set<String> bound = new HashSet<>();
        List<String> unreachable = new ArrayList<>();
        for (VersionProfile profile : VersionProfiles.all()) {
            for (MemberBinding binding : profile.bindings()) {
                String name = binding.ref().name();
                bound.add(name);
                if (!referenced.contains(name)) {
                    String entry = name + " [" + binding.group() + " in " + profile.id() + "]";
                    if (!unreachable.contains(entry)) {
                        unreachable.add(entry);
                    }
                }
            }
        }
        if (!unreachable.isEmpty()) {
            fail("MemberRef bindings never read by MinecraftBridge (dead surface): "
                    + String.join(", ", unreachable));
        }

        // The converse: every ref the bridge reads must be bound by at least one profile. An
        // invoked-but-never-bound ref would throw "unbound Minecraft member" at runtime with no
        // other guard to catch it.
        List<String> unbound = new ArrayList<>();
        for (String name : referenced) {
            if (!bound.contains(name)) {
                unbound.add(name);
            }
        }
        if (!unbound.isEmpty()) {
            fail("MinecraftBridge reads MemberRefs no profile binds: " + String.join(", ", unbound));
        }
    }

    /** The names of every {@code MemberRef} constant the class loads via {@code GETSTATIC}. */
    private static Set<String> referencedMemberRefs(Class<?> consumer) throws IOException {
        try (InputStream in = consumer.getResourceAsStream(consumer.getSimpleName() + ".class")) {
            if (in == null) {
                throw Assumptions.<RuntimeException>abort("cannot read bytecode for " + consumer.getName());
            }
            return referencedMemberRefs(in.readAllBytes());
        }
    }

    private static Set<String> referencedMemberRefs(byte[] classBytes) {
        Set<String> names = new HashSet<>();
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
                            names.add(fieldName);
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);
        return names;
    }

    /**
     * The compiled bytecode of every capability adapter under {@code ops/} (the bridge's
     * delegates). Located off the {@code MinecraftBridge} class's own location so the scan
     * does not have to name each adapter — a new adapter is picked up automatically.
     */
    private static List<byte[]> opsAdapterClassBytes() throws IOException {
        URL bridgeUrl = MinecraftBridge.class.getResource("MinecraftBridge.class");
        if (bridgeUrl == null || !"file".equals(bridgeUrl.getProtocol())) {
            throw Assumptions.<RuntimeException>abort("cannot locate compiled ops/ adapters from " + bridgeUrl);
        }
        Path minecraftDir = Path.of(bridgeUrl.getPath().replaceFirst("^/(?=[A-Za-z]:)", "")).getParent();
        Path opsDir = minecraftDir.resolve("ops");
        List<byte[]> classes = new ArrayList<>();
        if (!Files.isDirectory(opsDir)) {
            return classes;
        }
        try (var stream = Files.list(opsDir)) {
            for (Path entry : stream.filter(p -> p.toString().endsWith(".class")).toList()) {
                classes.add(Files.readAllBytes(entry));
            }
        }
        if (classes.isEmpty()) {
            throw Assumptions.<RuntimeException>abort("no compiled adapters found under " + opsDir);
        }
        return classes;
    }
}
