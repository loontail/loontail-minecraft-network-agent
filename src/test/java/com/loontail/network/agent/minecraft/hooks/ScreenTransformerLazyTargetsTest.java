package com.loontail.network.agent.minecraft.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.loader.MappingResolverNotReadyException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * The deferred-targets contract that lets the overlay work under Fabric/Quilt: the loader's mapping
 * resolver is unusable at premain, so {@link ScreenTransformer} computes its targets on the first class
 * transform. While the supplier reports {@link MappingResolverNotReadyException} the class is skipped and
 * a later load retries; once it resolves, the result is memoized (the supplier is not called again).
 */
class ScreenTransformerLazyTargetsTest {

    private static final String TARGET = "com/loontail/synthetic/LazyHookTarget";

    @Test
    void retriesWhileNotReadyThenResolvesOnceAndMemoizes() {
        byte[] original = synthesizeTickClass();
        AtomicBoolean ready = new AtomicBoolean(false);
        AtomicInteger supplierCalls = new AtomicInteger();
        Supplier<Map<String, List<ScreenTransformer.Hook>>> targets = () -> {
            supplierCalls.incrementAndGet();
            if (!ready.get()) {
                throw new MappingResolverNotReadyException("loader mappings not ready yet");
            }
            return Map.of(TARGET,
                    List.of(new ScreenTransformer.Hook("tick", "()V", HookKind.CLIENT_TICK)));
        };
        ScreenTransformer transformer = new ScreenTransformer(targets);

        // Not ready: the target is skipped (left untouched), and each attempt retries the supplier.
        assertNull(transformer.transform(null, TARGET, null, null, original),
                "a target is skipped while the resolver is not ready");
        assertNull(transformer.transform(null, TARGET, null, null, original), "still skipped");
        assertEquals(2, supplierCalls.get(), "every transform retries the supplier while not ready");

        // Ready: the target is now instrumented, and the result is memoized.
        ready.set(true);
        byte[] transformed = transformer.transform(null, TARGET, null, null, original);
        assertNotNull(transformed, "the target is instrumented once the resolver is ready");
        assertEquals(3, supplierCalls.get(), "the successful resolve is the third call");

        assertNotNull(transformer.transform(null, TARGET, null, null, original), "still instrumented");
        assertEquals(3, supplierCalls.get(), "targets are memoized — the supplier is not called again");
    }

    /** A trivial class with a {@code tick()V} for the CLIENT_TICK hook to instrument. */
    private static byte[] synthesizeTickClass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, TARGET, null, "java/lang/Object", null);

        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();

        MethodVisitor tick = cw.visitMethod(Opcodes.ACC_PUBLIC, "tick", "()V", null, null);
        tick.visitCode();
        tick.visitInsn(Opcodes.RETURN);
        tick.visitMaxs(0, 0);
        tick.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }
}
