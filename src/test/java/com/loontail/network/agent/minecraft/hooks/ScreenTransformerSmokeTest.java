package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.agent.minecraft.version.HookKind;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Bytecode-level smoke test for {@link ScreenTransformer} — no Minecraft, no
 * {@code client.txt}. Synthesizes a class whose {@code name+descriptor}s match a target
 * map for {@code CLIENT_TICK}, {@code RENDER_OVERLAY}, and a {@code MOUSE_CLICK} consume
 * guard, transforms it, then:
 * <ul>
 *   <li>asserts the {@code INVOKESTATIC}s to {@link LoontailHooks} were inserted;</li>
 *   <li>{@code defineClass}es and runs it, proving the JVM verifier accepts the
 *       hand-emitted {@code F_SAME}/{@code IRETURN} guard and that a guard returning
 *       {@code false} (overlay unset) falls through to the original body;</li>
 *   <li>asserts a non-target class and a corrupt buffer both return {@code null}
 *       (untouched / fail-safe), never throwing into class loading.</li>
 * </ul>
 */
class ScreenTransformerSmokeTest {

    private static final String HOOKS = "com/loontail/network/agent/minecraft/hooks/LoontailHooks";
    private static final String HOOKS_BINARY = "com.loontail.network.agent.minecraft.hooks.LoontailHooks";
    private static final String TARGET_INTERNAL = "com/loontail/synthetic/HookTarget";
    private static final String TARGET_BINARY = "com.loontail.synthetic.HookTarget";

    @Test
    void transformsHooksVerifiesAndFailsSafe() throws Exception {
        LoontailHooks.setOverlay(null); // the guard must fall through with no overlay installed

        byte[] original = synthesizeTargetClass();
        Map<String, List<ScreenTransformer.Hook>> targets = Map.of(TARGET_INTERNAL, List.of(
                new ScreenTransformer.Hook("tick", "()V", HookKind.CLIENT_TICK),
                new ScreenTransformer.Hook("render", "(Ljava/lang/Object;II)V", HookKind.RENDER_OVERLAY),
                new ScreenTransformer.Hook("mouseClicked", "(DDI)Z", HookKind.MOUSE_CLICK)));
        ScreenTransformer transformer = new ScreenTransformer(targets);

        byte[] transformed = transformer.transform(null, TARGET_INTERNAL, null, null, original);
        assertNotNull(transformed, "the target class is transformed");

        Set<String> injected = injectedHookCalls(transformed);
        assertTrue(injected.contains("onClientTick"), "CLIENT_TICK injects onClientTick");
        assertTrue(injected.contains("onRenderEnter"), "RENDER_OVERLAY injects onRenderEnter");
        assertTrue(injected.contains("onRenderExit"), "RENDER_OVERLAY injects onRenderExit");
        assertTrue(injected.contains("onMouseClick"), "MOUSE_CLICK injects onMouseClick");

        verifiesAndRuns(transformed);
        consumeGuardShortCircuitsWhenHookConsumes(transformed);
        leavesNonTargetsAndCorruptBuffersAlone(transformer, original);
    }

    /**
     * Load the transformed bytes against the real {@link LoontailHooks} (overlay unset) and invoke
     * each hooked method: proves the injected bytecode verifies, and that the consume guard falls
     * through to the original body (returns the body's {@code false}) when the hook does not consume.
     */
    private static void verifiesAndRuns(byte[] transformed) throws Exception {
        Class<?> generated = new BytesLoader().define(TARGET_BINARY, transformed);
        Object instance = generated.getDeclaredConstructor().newInstance(); // forces verification

        generated.getMethod("tick").invoke(instance);
        generated.getMethod("render", Object.class, int.class, int.class).invoke(instance, null, 0, 0);
        Object clicked = generated.getMethod("mouseClicked", double.class, double.class, int.class)
                .invoke(instance, 0.0, 0.0, 0);
        assertEquals(Boolean.FALSE, clicked,
                "the consume guard falls through to the original body when no overlay is set");
    }

    /**
     * Drive the other half of the consume guard: bind the transformed class to a stub
     * {@link LoontailHooks} whose {@code onMouseClick} returns {@code true}, and assert
     * {@code mouseClicked} returns {@code true} — i.e. the injected {@code if (hook) return true;}
     * short-circuits before the original body (which returns {@code false}) can run. (The real
     * {@code NetworkOverlay} is {@code final}, so a consuming overlay can't be subclassed; a stub
     * hooks class loaded child-first is the offline way to exercise this branch.)
     */
    private static void consumeGuardShortCircuitsWhenHookConsumes(byte[] transformed) throws Exception {
        ConsumeLoader loader = new ConsumeLoader(synthesizeStubHooks());
        Class<?> generated = loader.defineTarget(transformed);
        Object instance = generated.getDeclaredConstructor().newInstance();
        Object clicked = generated.getMethod("mouseClicked", double.class, double.class, int.class)
                .invoke(instance, 0.0, 0.0, 0);
        assertEquals(Boolean.TRUE, clicked,
                "a consuming hook makes the guard return true, skipping the original body");
    }

    private static void leavesNonTargetsAndCorruptBuffersAlone(ScreenTransformer transformer,
                                                               byte[] original) {
        assertNull(transformer.transform(null, "some/other/Class", null, null, original),
                "a non-target class is left untouched (null)");
        assertNull(transformer.transform(null, TARGET_INTERNAL, null, null, new byte[] {1, 2, 3}),
                "a corrupt buffer for a target fails safe (null), never throws");
    }

    /** A synthetic class with a tick()/render(Object,int,int)/mouseClicked(double,double,int) to hook. */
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
        click.visitInsn(Opcodes.ICONST_0); // the original body: return false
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

    /** A stand-in LoontailHooks whose onMouseClick consumes (returns true); the rest are no-op. */
    private static byte[] synthesizeStubHooks() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOOKS, null, "java/lang/Object", null);
        emitStaticReturnVoid(cw, "onClientTick", "()V");
        emitStaticReturnVoid(cw, "onRenderEnter", "(Ljava/lang/Object;Ljava/lang/Object;II)V");
        emitStaticReturnVoid(cw, "onRenderExit", "()V");

        MethodVisitor click = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "onMouseClick",
                "(Ljava/lang/Object;DDI)Z", null, null);
        click.visitCode();
        click.visitInsn(Opcodes.ICONST_1); // consume the click
        click.visitInsn(Opcodes.IRETURN);
        click.visitMaxs(0, 0);
        click.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitStaticReturnVoid(ClassWriter cw, String name, String descriptor) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor,
                null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    /** The names of the LoontailHooks methods that the transformed class calls via INVOKESTATIC. */
    private static Set<String> injectedHookCalls(byte[] classBytes) {
        Set<String> names = new HashSet<>();
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String methodName,
                                                String methodDescriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKESTATIC && HOOKS.equals(owner)) {
                            names.add(methodName);
                        }
                    }
                };
            }
        }, 0);
        return names;
    }

    /** Minimal class loader that turns the transformed bytes into a live Class. */
    private static final class BytesLoader extends ClassLoader {
        Class<?> define(String binaryName, byte[] bytes) {
            return defineClass(binaryName, bytes, 0, bytes.length);
        }
    }

    /**
     * Loads the transformed target child-first <em>only</em> for {@code LoontailHooks}, binding it
     * to the supplied stub bytes so the injected {@code INVOKESTATIC} resolves to the stub (not the
     * real hooks on the parent classpath). Everything else delegates to the parent.
     */
    private static final class ConsumeLoader extends ClassLoader {
        private final byte[] stubHooks;

        ConsumeLoader(byte[] stubHooks) {
            super(ScreenTransformerSmokeTest.class.getClassLoader());
            this.stubHooks = stubHooks;
        }

        Class<?> defineTarget(byte[] bytes) {
            return defineClass(TARGET_BINARY, bytes, 0, bytes.length);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (HOOKS_BINARY.equals(name)) {
                    Class<?> stub = findLoadedClass(name);
                    if (stub == null) {
                        stub = defineClass(name, stubHooks, 0, stubHooks.length);
                    }
                    if (resolve) {
                        resolveClass(stub);
                    }
                    return stub;
                }
                return super.loadClass(name, resolve);
            }
        }
    }
}
