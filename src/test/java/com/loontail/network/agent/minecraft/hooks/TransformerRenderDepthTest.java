package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.agent.minecraft.version.HookKind;

import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Gate for the render-depth exception-pairing fix (W6-T02, audit mc-hooks#47): a
 * {@code Screen.render()} that exits by THROWING must still run {@code onRenderExit}, so a
 * mid-render throw can't leak {@code renderDepth} and silently disable the overlay for the
 * session.
 *
 * <p>For each shape we synthesize a {@code render(Object,int,int)} target, transform it,
 * bind it child-first to a stub {@link LoontailHooks} that counts {@code onRenderEnter}/
 * {@code onRenderExit}, then {@code defineClass}+instantiate+invoke. The {@code defineClass}
 * (and the subsequent invoke) run the JVM verifier over the hand-emitted catch-all handler
 * frame — a wrong frame would be a {@code VerifyError} at class load, which is itself the
 * regression we are guarding (a broken overlay). We assert:
 * <ul>
 *   <li>a render body that THROWS still runs {@code onRenderExit} exactly once, and the
 *       throwable still propagates (the handler rethrows);</li>
 *   <li>a render body that RETURNS normally still runs {@code onRenderExit} exactly once
 *       (no double-exit from the added handler);</li>
 *   <li>both transformed classes pass verification ({@code defineClass} + instantiate
 *       succeed).</li>
 * </ul>
 */
class TransformerRenderDepthTest {

    private static final String HOOKS = "com/loontail/network/agent/minecraft/hooks/LoontailHooks";
    private static final String HOOKS_BINARY = "com.loontail.network.agent.minecraft.hooks.LoontailHooks";
    private static final String TARGET_INTERNAL = "com/loontail/synthetic/RenderDepthTarget";
    private static final String TARGET_BINARY = "com.loontail.synthetic.RenderDepthTarget";
    private static final String RENDER_DESCRIPTOR = "(Ljava/lang/Object;II)V";

    @Test
    void onRenderExitRunsAndVerifiesWhenTheRenderBodyThrows() throws Exception {
        byte[] transformed = transformRender(synthesizeRenderTarget(true));
        CountingHooksLoader loader = new CountingHooksLoader();
        Class<?> target = loader.defineTarget(transformed); // defineClass → JVM verifier runs
        Object instance = target.getDeclaredConstructor().newInstance();

        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> target.getMethod("render", Object.class, int.class, int.class)
                        .invoke(instance, null, 0, 0),
                "the render body's throwable still propagates out (the handler rethrows it)");
        assertTrue(thrown.getCause() instanceof RuntimeException,
                "the original RuntimeException propagates, not a verifier/handler error");

        assertEquals(1, loader.enters(), "onRenderEnter ran once at entry");
        assertEquals(1, loader.exits(),
                "onRenderExit STILL ran on the throw path (depth cannot leak) — the W6-T02 fix");
    }

    @Test
    void onRenderExitRunsOnceAndVerifiesWhenTheRenderBodyReturnsNormally() throws Exception {
        byte[] transformed = transformRender(synthesizeRenderTarget(false));
        CountingHooksLoader loader = new CountingHooksLoader();
        Class<?> target = loader.defineTarget(transformed);
        Object instance = target.getDeclaredConstructor().newInstance();

        target.getMethod("render", Object.class, int.class, int.class).invoke(instance, null, 0, 0);

        assertEquals(1, loader.enters(), "onRenderEnter ran once at entry");
        assertEquals(1, loader.exits(),
                "onRenderExit ran exactly once on the normal path (no double-exit from the handler)");
    }

    /**
     * The real-world frame stress: a render body with its OWN branch (so the original carries a
     * StackMapTable frame) that throws on one arm and returns on the other. After transform the
     * method has BOTH the original frame AND the hand-emitted catch-all handler frame, so this
     * exercises emitting our handler frame AFTER an existing frame under COMPUTE_MAXS — the
     * condition a frame-trivial target would miss. Both arms must verify and exit exactly once.
     */
    @Test
    void onRenderExitRunsOnceAndVerifiesAcrossBranchesWithOriginalFrames() throws Exception {
        byte[] transformed = transformRender(synthesizeBranchingRenderTarget());

        // mouseX == 0 → the IFEQ arm returns normally.
        CountingHooksLoader returnPath = new CountingHooksLoader();
        Class<?> rt = returnPath.defineTarget(transformed); // defineClass → verifier over both frames
        Object ri = rt.getDeclaredConstructor().newInstance();
        rt.getMethod("render", Object.class, int.class, int.class).invoke(ri, null, 0, 0);
        assertEquals(1, returnPath.enters(), "branch/return: onRenderEnter once");
        assertEquals(1, returnPath.exits(), "branch/return: onRenderExit once on the normal arm");

        // mouseX != 0 → the throw arm; onRenderExit must still run via the handler.
        CountingHooksLoader throwPath = new CountingHooksLoader();
        Class<?> tt = throwPath.defineTarget(transformed);
        Object ti = tt.getDeclaredConstructor().newInstance();
        InvocationTargetException thrown = assertThrows(InvocationTargetException.class,
                () -> tt.getMethod("render", Object.class, int.class, int.class).invoke(ti, null, 1, 0));
        assertTrue(thrown.getCause() instanceof RuntimeException, "the throw arm's exception propagates");
        assertEquals(1, throwPath.enters(), "branch/throw: onRenderEnter once");
        assertEquals(1, throwPath.exits(), "branch/throw: onRenderExit STILL ran via the handler");
    }

    private static byte[] transformRender(byte[] original) {
        byte[] transformed = new ScreenTransformer(Map.of(TARGET_INTERNAL,
                List.of(new ScreenTransformer.Hook("render", RENDER_DESCRIPTOR, HookKind.RENDER_OVERLAY))))
                .transform(null, TARGET_INTERNAL, null, null, original);
        assertNotNull(transformed, "the render target is transformed");
        assertTrue(injectsExit(transformed), "transform injects an onRenderExit call");
        return transformed;
    }

    /** A target whose {@code render(Object,int,int)} either throws a RuntimeException or returns. */
    private static byte[] synthesizeRenderTarget(boolean throwBody) {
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

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "render", RENDER_DESCRIPTOR, null, null);
        mv.visitCode();
        if (throwBody) {
            mv.visitTypeInsn(Opcodes.NEW, "java/lang/RuntimeException");
            mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "()V", false);
            mv.visitInsn(Opcodes.ATHROW); // no RETURN at all → exit only reachable via the handler
        } else {
            mv.visitInsn(Opcodes.RETURN);
        }
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * A target whose {@code render(Object,int,int)} branches on {@code mouseX}: {@code == 0} returns,
     * else throws. The branch makes the original method carry a StackMapTable frame at the join.
     */
    private static byte[] synthesizeBranchingRenderTarget() {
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

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "render", RENDER_DESCRIPTOR, null, null);
        mv.visitCode();
        Label ret = new Label();
        mv.visitVarInsn(Opcodes.ILOAD, 2); // mouseX
        mv.visitJumpInsn(Opcodes.IFEQ, ret); // mouseX == 0 → return arm (a frame lands at 'ret')
        mv.visitTypeInsn(Opcodes.NEW, "java/lang/RuntimeException");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/RuntimeException", "<init>", "()V", false);
        mv.visitInsn(Opcodes.ATHROW);
        mv.visitLabel(ret);
        mv.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    /**
     * A stand-in {@link LoontailHooks} with public static counters: {@code onRenderEnter} and
     * {@code onRenderExit} bump them so the test can prove the exit ran on the throw path. The
     * other hooks are no-op/false (unused here but present so the class is self-consistent).
     */
    private static byte[] synthesizeCountingHooks() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOOKS, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "enters", "I", null, 0).visitEnd();
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "exits", "I", null, 0).visitEnd();

        emitCounterBump(cw, "onRenderEnter", "(Ljava/lang/Object;Ljava/lang/Object;II)V", "enters");
        emitCounterBump(cw, "onRenderExit", "()V", "exits");
        emitStaticReturnVoid(cw, "onClientTick", "()V");
        emitStaticReturnFalse(cw, "onMouseClick", "(Ljava/lang/Object;DDI)Z");
        emitStaticReturnFalse(cw, "onMouseScroll", "(Ljava/lang/Object;DDDD)Z");
        emitStaticReturnFalse(cw, "onKeyPress", "(Ljava/lang/Object;III)Z");
        emitStaticReturnFalse(cw, "onCharTyped", "(Ljava/lang/Object;CI)Z");
        emitStaticReturnFalse(cw, "onKeyPressEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
        emitStaticReturnFalse(cw, "onMouseClickEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
        emitStaticReturnFalse(cw, "onCharTypedEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitCounterBump(ClassWriter cw, String name, String descriptor, String counter) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor,
                null, null);
        mv.visitCode();
        mv.visitFieldInsn(Opcodes.GETSTATIC, HOOKS, counter, "I");
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IADD);
        mv.visitFieldInsn(Opcodes.PUTSTATIC, HOOKS, counter, "I");
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitStaticReturnVoid(ClassWriter cw, String name, String descriptor) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor,
                null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitStaticReturnFalse(ClassWriter cw, String name, String descriptor) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor,
                null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static boolean injectsExit(byte[] classBytes) {
        boolean[] found = {false};
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             String signature, String[] exceptions) {
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String methodName,
                                                String methodDescriptor, boolean isInterface) {
                        if (opcode == Opcodes.INVOKESTATIC && HOOKS.equals(owner)
                                && "onRenderExit".equals(methodName)) {
                            found[0] = true;
                        }
                    }
                };
            }
        }, 0);
        return found[0];
    }

    /**
     * Loads the transformed target child-first only for {@code LoontailHooks}, binding it to the
     * counting stub so the injected {@code INVOKESTATIC onRenderEnter/onRenderExit} resolve to the
     * counters; everything else delegates to the parent.
     */
    private static final class CountingHooksLoader extends ClassLoader {
        private final byte[] stubHooks = synthesizeCountingHooks();
        private Class<?> stub;

        CountingHooksLoader() {
            super(TransformerRenderDepthTest.class.getClassLoader());
        }

        Class<?> defineTarget(byte[] bytes) {
            return defineClass(TARGET_BINARY, bytes, 0, bytes.length);
        }

        int enters() throws Exception {
            return stub.getField("enters").getInt(null);
        }

        int exits() throws Exception {
            return stub.getField("exits").getInt(null);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                if (HOOKS_BINARY.equals(name)) {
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
