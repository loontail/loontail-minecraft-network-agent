package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import com.loontail.network.agent.minecraft.version.HookKind;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Characterization net for every {@link HookKind} × injection-shape the
 * {@link ScreenTransformer} actually produces (pins A-consumeguard, A-eventshape), landed
 * before any refactor of the transformer. For each case we synthesize a target method with
 * the right name+descriptor, run {@code transform()}, assert the expected
 * {@code INVOKESTATIC LoontailHooks.*} was injected, then {@code defineClass}+instantiate so
 * the JVM verifier runs over the hand-emitted {@code F_SAME}/{@code IRETURN} guard. For the
 * input kinds we drive BOTH the consume branch (a child-first stub {@code LoontailHooks}
 * returning {@code true} → the guard returns {@code true}) and the fall-through (the real
 * {@code LoontailHooks}, overlay unset → the original body's {@code false}).
 *
 * <p>The transformer's input kinds split by {@link HookKind} shape: {@code MOUSE_CLICK},
 * {@code KEY_PRESS} and {@code CHAR_TYPED} each have a primitive form AND a 1.21.9+
 * event-record form (first parameter is a reference type → {@code onXxxEvent}).
 * {@code MOUSE_SCROLL} has ONLY a primitive form: {@code mouseScrolled} never gained a record
 * variant, so {@code ScreenTransformer} has no {@code eventShape} branch for it (feeding it an
 * event-shaped descriptor would emit the primitive {@code DLOAD}s over a reference slot and
 * fail the verifier — it is not a supported path, so there is no MOUSE_SCROLL event-record
 * case here). That yields nine real, defineClass-verified cases: CLIENT_TICK + RENDER_OVERLAY
 * + four primitive input kinds + three event-record input kinds.
 */
class TransformerHookKindTest {

    private static final String HOOKS = "com/loontail/network/agent/minecraft/hooks/LoontailHooks";
    private static final String HOOKS_BINARY = "com.loontail.network.agent.minecraft.hooks.LoontailHooks";
    private static final String TARGET_INTERNAL = "com/loontail/synthetic/HookKindTarget";
    private static final String TARGET_BINARY = "com.loontail.synthetic.HookKindTarget";

    /** One transformer case: a target method shape and the hook calls it must inject. */
    private record Case(String name, HookKind kind, String method, String descriptor,
                        boolean input, List<String> expectedCalls) {
    }

    private static Case voidCase(String name, HookKind kind, String method, String descriptor,
                                 String... calls) {
        return new Case(name, kind, method, descriptor, false, List.of(calls));
    }

    private static Case inputCase(String name, HookKind kind, String method, String descriptor,
                                  String call) {
        return new Case(name, kind, method, descriptor, true, List.of(call));
    }

    private static List<Case> cases() {
        return List.of(
                voidCase("CLIENT_TICK", HookKind.CLIENT_TICK, "tick", "()V", "onClientTick"),
                voidCase("RENDER_OVERLAY", HookKind.RENDER_OVERLAY, "render", "(Ljava/lang/Object;II)V",
                        "onRenderEnter", "onRenderExit"),

                inputCase("MOUSE_CLICK primitive", HookKind.MOUSE_CLICK, "mouseClicked", "(DDI)Z",
                        "onMouseClick"),
                inputCase("MOUSE_CLICK event", HookKind.MOUSE_CLICK, "mouseClicked",
                        "(Ljava/lang/Object;Z)Z", "onMouseClickEvent"),

                inputCase("MOUSE_SCROLL primitive", HookKind.MOUSE_SCROLL, "mouseScrolled", "(DDDD)Z",
                        "onMouseScroll"),

                inputCase("KEY_PRESS primitive", HookKind.KEY_PRESS, "keyPressed", "(III)Z",
                        "onKeyPress"),
                inputCase("KEY_PRESS event", HookKind.KEY_PRESS, "keyPressed", "(Ljava/lang/Object;)Z",
                        "onKeyPressEvent"),

                inputCase("CHAR_TYPED primitive", HookKind.CHAR_TYPED, "charTyped", "(CI)Z",
                        "onCharTyped"),
                inputCase("CHAR_TYPED event", HookKind.CHAR_TYPED, "charTyped", "(Ljava/lang/Object;)Z",
                        "onCharTypedEvent"));
    }

    @TestFactory
    Stream<DynamicTest> hookKindCases() {
        return cases().stream().map(c -> dynamicTest(c.name(), () -> verifyCase(c)));
    }

    private static void verifyCase(Case c) throws Exception {
        LoontailHooks.setOverlay(null);
        byte[] original = synthesizeTarget(c);
        byte[] transformed = new ScreenTransformer(Map.of(TARGET_INTERNAL,
                List.of(new ScreenTransformer.Hook(c.method(), c.descriptor(), c.kind()))))
                .transform(null, TARGET_INTERNAL, null, null, original);
        assertNotNull(transformed, c.name() + ": target is transformed");

        Set<String> injected = injectedHookCalls(transformed);
        for (String call : c.expectedCalls()) {
            assertTrue(injected.contains(call),
                    c.name() + ": injects INVOKESTATIC LoontailHooks." + call + " (got " + injected + ")");
        }

        // defineClass + instantiate against the real LoontailHooks runs the JVM verifier over
        // the injected bytecode (overlay unset, so input guards fall through to the body).
        Class<?> generated = new BytesLoader().define(TARGET_BINARY, transformed);
        Object instance = generated.getDeclaredConstructor().newInstance();
        Object fellThrough = invoke(generated, instance, c);
        if (!c.input()) {
            return; // void hooks: instantiation + invocation already ran the JVM verifier
        }
        assertEquals(Boolean.FALSE, fellThrough,
                c.name() + ": with no overlay the guard falls through to the original body (false)");

        // Bind the SAME transformed bytes to a stub LoontailHooks whose input hooks all consume
        // (return true): the injected `if (hook) return true;` must short-circuit the body.
        ConsumeLoader consume = new ConsumeLoader(synthesizeStubHooks());
        Class<?> consuming = consume.defineTarget(transformed);
        Object consumingInstance = consuming.getDeclaredConstructor().newInstance();
        Object consumed = invoke(consuming, consumingInstance, c);
        assertEquals(Boolean.TRUE, consumed,
                c.name() + ": a consuming hook makes the guard return true, skipping the body");
    }

    private static Object invoke(Class<?> generated, Object instance, Case c) throws Exception {
        return generated.getMethod(c.method(), paramTypes(c.descriptor())).invoke(instance, args(c.descriptor()));
    }

    /** A target class with a constructor and the single hooked method (body returns false/void). */
    private static byte[] synthesizeTarget(Case c) {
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

        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, c.method(), c.descriptor(), null, null);
        mv.visitCode();
        if (c.input()) {
            mv.visitInsn(Opcodes.ICONST_0); // original body: return false (not consumed)
            mv.visitInsn(Opcodes.IRETURN);
        } else {
            mv.visitInsn(Opcodes.RETURN);
        }
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    /** A stand-in LoontailHooks: void hooks are no-ops; every boolean input hook consumes (true). */
    private static byte[] synthesizeStubHooks() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, HOOKS, null, "java/lang/Object", null);
        emitStaticReturnVoid(cw, "onClientTick", "()V");
        emitStaticReturnVoid(cw, "onRenderEnter", "(Ljava/lang/Object;Ljava/lang/Object;II)V");
        emitStaticReturnVoid(cw, "onRenderExit", "()V");
        emitStaticReturnTrue(cw, "onMouseClick", "(Ljava/lang/Object;DDI)Z");
        emitStaticReturnTrue(cw, "onMouseClickEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
        emitStaticReturnTrue(cw, "onMouseScroll", "(Ljava/lang/Object;DDDD)Z");
        emitStaticReturnTrue(cw, "onKeyPress", "(Ljava/lang/Object;III)Z");
        emitStaticReturnTrue(cw, "onKeyPressEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
        emitStaticReturnTrue(cw, "onCharTyped", "(Ljava/lang/Object;CI)Z");
        emitStaticReturnTrue(cw, "onCharTypedEvent", "(Ljava/lang/Object;Ljava/lang/Object;)Z");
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

    private static void emitStaticReturnTrue(ClassWriter cw, String name, String descriptor) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, descriptor,
                null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    /** The LoontailHooks methods the transformed class calls via INVOKESTATIC. */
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

    /** Reflection parameter types for a hooked method descriptor (only the shapes used here). */
    private static Class<?>[] paramTypes(String descriptor) {
        String params = descriptor.substring(1, descriptor.indexOf(')'));
        List<Class<?>> types = new java.util.ArrayList<>();
        int i = 0;
        while (i < params.length()) {
            char ch = params.charAt(i);
            switch (ch) {
                case 'D' -> types.add(double.class);
                case 'I' -> types.add(int.class);
                case 'C' -> types.add(char.class);
                case 'Z' -> types.add(boolean.class);
                case 'L' -> {
                    types.add(Object.class);
                    i = params.indexOf(';', i);
                }
                default -> throw new IllegalArgumentException("unhandled descriptor char: " + ch);
            }
            i++;
        }
        return types.toArray(new Class<?>[0]);
    }

    /** Zeroed/null arguments matching {@link #paramTypes}. */
    private static Object[] args(String descriptor) {
        Class<?>[] types = paramTypes(descriptor);
        Object[] values = new Object[types.length];
        for (int i = 0; i < types.length; i++) {
            if (types[i] == double.class) {
                values[i] = 0.0;
            } else if (types[i] == int.class) {
                values[i] = 0;
            } else if (types[i] == char.class) {
                values[i] = (char) 0;
            } else if (types[i] == boolean.class) {
                values[i] = false;
            } else {
                values[i] = null;
            }
        }
        return values;
    }

    private static final class BytesLoader extends ClassLoader {
        Class<?> define(String binaryName, byte[] bytes) {
            return defineClass(binaryName, bytes, 0, bytes.length);
        }
    }

    /**
     * Loads the transformed target child-first only for {@code LoontailHooks}, binding it to the
     * supplied stub bytes so the injected {@code INVOKESTATIC} resolves to the stub. Everything
     * else delegates to the parent.
     */
    private static final class ConsumeLoader extends ClassLoader {
        private final byte[] stubHooks;

        ConsumeLoader(byte[] stubHooks) {
            super(TransformerHookKindTest.class.getClassLoader());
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
