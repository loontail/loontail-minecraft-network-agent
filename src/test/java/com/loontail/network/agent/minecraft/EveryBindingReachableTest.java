package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.minecraft.version.VersionProfiles;
import com.loontail.network.agent.test.Assert;
import com.loontail.network.agent.test.SkipException;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Turns dead-binding detection into a build gate. {@link MinecraftBridge} is the sole
 * consumer of {@code MemberRef} constants (the typed facade); a ref bound by the profile
 * but never read by the bridge is dead weight — and if it is CORE, a future signature
 * drift in that unused member disables the whole UI for nothing. This scans the bridge's
 * bytecode for the {@code GETSTATIC MemberRef.*} it references and asserts every bound
 * ref appears, so the version surface cannot silently grow back.
 */
public final class EveryBindingReachableTest {

    private static final String MEMBER_REF = "com/loontail/network/agent/minecraft/version/MemberRef";

    public static void run() throws IOException {
        Set<String> referenced = referencedMemberRefs(MinecraftBridge.class);

        // Union the bindings of EVERY registered profile, not just ModernProfile: the new-era refs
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
            Assert.fail("MemberRef bindings never read by MinecraftBridge (dead surface): "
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
            Assert.fail("MinecraftBridge reads MemberRefs no profile binds: " + String.join(", ", unbound));
        }
    }

    /** The names of every {@code MemberRef} constant the class loads via {@code GETSTATIC}. */
    private static Set<String> referencedMemberRefs(Class<?> consumer) throws IOException {
        Set<String> names = new HashSet<>();
        try (InputStream in = consumer.getResourceAsStream(consumer.getSimpleName() + ".class")) {
            if (in == null) {
                throw new SkipException("cannot read bytecode for " + consumer.getName());
            }
            ClassReader reader = new ClassReader(in.readAllBytes());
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
        }
        return names;
    }
}
