package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.bridge.LoontailHooks;
import com.loontail.network.agent.minecraft.version.HookKind;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Executable contract net for {@link ScreenTransformer}'s ASM core (pins A-computemaxs,
 * B-isolation), landed before any refactor of the transformer.
 *
 * <ul>
 *   <li><b>COMPUTE_MAXS</b> — the writer must keep the input's stack-map frames (and emit
 *       maxs only) instead of recomputing frames with {@code COMPUTE_FRAMES}. Recomputation
 *       would load Minecraft's obfuscated class hierarchy mid-transform (the writer's
 *       {@code getCommonSuperClass} reflects over the live classpath), which is unsafe while
 *       the class that owns those types is itself being defined. We pin this two ways: the
 *       transformed output still verifies and runs under the JVM verifier, and the writer is
 *       constructed with {@code COMPUTE_MAXS} (asserted against the production source so a
 *       switch to {@code COMPUTE_FRAMES} reds the build — the injection shapes are
 *       deliberately frame-trivial, so only a source/flag assertion catches that flip).</li>
 *   <li><b>B-isolation</b> — {@code transform()} returns {@code null} (never throws into class
 *       loading) for a non-target class and for a corrupt class buffer.</li>
 * </ul>
 *
 * <p>Descriptors are hardcoded as the pin (the version-driven HookAbiTable arrives later and
 * will re-point this test).
 */
class TransformerContractTest {

    private static final String TARGET_INTERNAL = "com/loontail/synthetic/ContractTarget";
    private static final String TARGET_BINARY = "com.loontail.synthetic.ContractTarget";

    private static ScreenTransformer transformerFor(String className) {
        return new ScreenTransformer(Map.of(className, List.of(
                new ScreenTransformer.Hook("tick", "()V", HookKind.CLIENT_TICK),
                new ScreenTransformer.Hook("render", "(Ljava/lang/Object;II)V", HookKind.RENDER_OVERLAY),
                new ScreenTransformer.Hook("mouseClicked", "(DDI)Z", HookKind.MOUSE_CLICK))));
    }

    @Test
    void transformedClassVerifiesAndRuns() throws Exception {
        LoontailHooks.setSink(null);
        byte[] original = synthesizeTargetClass();
        byte[] transformed = transformerFor(TARGET_INTERNAL)
                .transform(null, TARGET_INTERNAL, null, null, original);
        assertNotNull(transformed, "a target class is transformed");

        // newInstance() forces the JVM verifier to accept the COMPUTE_MAXS output (maxs grown,
        // input frames preserved); a COMPUTE_FRAMES regression that mis-emitted frames would
        // throw VerifyError here.
        Class<?> generated = new BytesLoader().define(TARGET_BINARY, transformed);
        Object instance = generated.getDeclaredConstructor().newInstance();
        generated.getMethod("tick").invoke(instance);
        generated.getMethod("render", Object.class, int.class, int.class).invoke(instance, null, 0, 0);
        generated.getMethod("mouseClicked", double.class, double.class, int.class)
                .invoke(instance, 0.0, 0.0, 0);
    }

    @Test
    void writerIsBuiltWithComputeMaxsNotComputeFrames() throws IOException {
        // Flag inspection: the writer construction is internal to transform(), so the robust,
        // deterministic pin is the production source. The injection shapes (entry calls + an
        // F_SAME fall-through) verify identically under either flag, so a behavioral probe
        // cannot distinguish them — only this assertion reds the build on a flip.
        String source = Files.readString(Path.of(System.getProperty("user.dir"),
                "src", "main", "java", "com", "loontail", "network", "agent", "minecraft",
                "hooks", "ScreenTransformer.java"));
        assertTrue(source.contains("new ClassWriter(reader, ClassWriter.COMPUTE_MAXS)"),
                "ScreenTransformer must build its ClassWriter with COMPUTE_MAXS "
                        + "(no class-hierarchy loading mid-transform)");
        assertFalse(source.contains("COMPUTE_FRAMES"),
                "ScreenTransformer must not use COMPUTE_FRAMES (would reflect over the live "
                        + "Minecraft classpath while the class is being transformed)");
    }

    @Test
    void nonTargetClassIsLeftUntouched() {
        byte[] original = synthesizeTargetClass();
        assertNull(transformerFor(TARGET_INTERNAL)
                        .transform(null, "some/other/Class", null, null, original),
                "a non-target class is left untouched (null)");
    }

    @Test
    void corruptBufferFailsSafeToNull() {
        // A buffer that ClassReader cannot parse must fail safe (null), never throwing into
        // class loading and never breaking the host JVM.
        assertNull(transformerFor(TARGET_INTERNAL)
                        .transform(null, TARGET_INTERNAL, null, null, new byte[] {1, 2, 3}),
                "a corrupt buffer for a target fails safe (null), never throws");
    }

    /** A class with tick()/render(Object,int,int)/mouseClicked(double,double,int) to hook. */
    private static byte[] synthesizeTargetClass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET_INTERNAL, null,
                "java/lang/Object", null);

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        emitReturnVoid(cw, "tick", "()V");
        emitReturnVoid(cw, "render", "(Ljava/lang/Object;II)V");

        MethodVisitor click = cw.visitMethod(Opcodes.ACC_PUBLIC, "mouseClicked", "(DDI)Z", null, null);
        click.visitCode();
        click.visitInsn(Opcodes.ICONST_0);
        click.visitInsn(Opcodes.IRETURN);
        click.visitMaxs(0, 0);
        click.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitReturnVoid(ClassWriter cw, String name, String descriptor) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, name, descriptor, null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static final class BytesLoader extends ClassLoader {
        Class<?> define(String binaryName, byte[] bytes) {
            return defineClass(binaryName, bytes, 0, bytes.length);
        }
    }
}
