package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.loader.MappingResolverNotReadyException;

import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Instruments Minecraft's obfuscated classes so the Loontail Network UI is drawn
 * and driven inside the game. It injects a single static {@link LoontailHooks} call
 * into each targeted method; the methods and the {@link HookKind} to inject are
 * decided per version by the active {@code VersionProfile} (see {@link Hooks}).
 *
 * <p>Two injection shapes are used, both safe under {@code COMPUTE_MAXS} (no class
 * hierarchy loading, which would be unsafe mid-transform):
 * <ul>
 *   <li><b>void calls</b> — {@link HookKind#CLIENT_TICK} at entry; for
 *       {@link HookKind#RENDER_OVERLAY}, {@code onRenderEnter} at entry and
 *       {@code onRenderExit} before each {@code RETURN} AND from a catch-all handler
 *       wrapping the body, so the exit runs even when {@code render()} exits by throwing
 *       (the handler frame is hand-emitted with empty locals, the verifier-safe shape
 *       under {@code COMPUTE_MAXS}). They load only the provably-live locals and call a
 *       {@code void} hook.</li>
 *   <li><b>consume guards</b> — the input kinds call a {@code boolean} hook at entry
 *       and, if it returns {@code true}, {@code return true} immediately. The single
 *       branch target is the method's initial frame, emitted as an explicit
 *       {@code F_SAME} frame so the verifier stays happy.</li>
 * </ul>
 */
public final class ScreenTransformer implements ClassFileTransformer {

    private static final String HOOKS = "com/loontail/network/agent/minecraft/hooks/LoontailHooks";

    /** One method to instrument: its obfuscated {@code name+descriptor} and what to inject. */
    public record Hook(String name, String descriptor, HookKind kind) {
    }

    /**
     * Runtime internal class name ({@code a/b/C}) → methods to instrument. Resolved lazily and
     * memoized: under Fabric/Quilt the names come from the loader's mapping resolver, which is not
     * usable at premain (it boots with the game), so target computation is deferred to the first class
     * transform that succeeds — still well before Minecraft's Screen classes load.
     */
    private final Supplier<Map<String, List<Hook>>> targetsSupplier;
    private volatile Map<String, List<Hook>> targets;

    /** Eager targets (already resolved) — used by tests and a ready-at-construction namespace. */
    public ScreenTransformer(Map<String, List<Hook>> targets) {
        this.targets = targets;
        this.targetsSupplier = () -> targets;
    }

    /**
     * Deferred targets: the supplier is invoked on the first transform and memoized. It may throw
     * {@link MappingResolverNotReadyException} while the loader's mappings are not yet available; the
     * transform is then skipped and a later class load retries.
     */
    public ScreenTransformer(Supplier<Map<String, List<Hook>>> targetsSupplier) {
        this.targetsSupplier = targetsSupplier;
    }

    @Override
    public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                            ProtectionDomain protectionDomain, byte[] classfileBuffer) {
        Map<String, List<Hook>> resolved = resolveTargets();
        if (resolved == null) {
            return null; // loader mappings not ready yet — a later class load retries
        }
        List<Hook> hooks = resolved.get(className);
        if (hooks == null) {
            return null;
        }
        try {
            ClassReader reader = new ClassReader(classfileBuffer);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            reader.accept(new HookingClassVisitor(writer, hooks), 0);
            AgentLog.HOOKS.info("Instrumented Minecraft class " + className + " for the in-game UI");
            return writer.toByteArray();
        } catch (Throwable failure) {
            // Never break class loading; just leave the class untouched.
            AgentLog.HOOKS.warn("Failed to instrument " + className + "; some UI hooks disabled", failure);
            return null;
        }
    }

    /**
     * The memoized targets, computed on first use. Returns {@code null} (skip this class, retry on the
     * next) while the loader's mapping resolver is not yet ready; any other supplier outcome is memoized.
     */
    private Map<String, List<Hook>> resolveTargets() {
        Map<String, List<Hook>> resolved = targets;
        return resolved != null ? resolved : computeTargets();
    }

    private synchronized Map<String, List<Hook>> computeTargets() {
        if (targets != null) {
            return targets;
        }
        try {
            Map<String, List<Hook>> resolved = targetsSupplier.get();
            targets = resolved;
            AgentLog.HOOKS.info("Instrumentation targets resolved (" + resolved.size() + " class(es))");
            return resolved;
        } catch (MappingResolverNotReadyException notReady) {
            return null;
        }
    }

    private static final class HookingClassVisitor extends ClassVisitor {
        private final List<Hook> hooks;

        HookingClassVisitor(ClassVisitor next, List<Hook> hooks) {
            super(Opcodes.ASM9, next);
            this.hooks = hooks;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor,
                                         String signature, String[] exceptions) {
            MethodVisitor visitor = super.visitMethod(access, name, descriptor, signature, exceptions);
            for (Hook hook : hooks) {
                if (name.equals(hook.name()) && descriptor.equals(hook.descriptor())) {
                    return new HookInjector(visitor, hook.kind(), descriptor);
                }
            }
            return visitor;
        }
    }

    private static final class HookInjector extends MethodVisitor {
        private final HookKind kind;
        private final String descriptor;

        // RENDER_OVERLAY only: the protected region [start, end) over the original body and
        // its catch-all handler, so onRenderExit runs whether render() returns or throws.
        private Label renderTryStart;
        private Label renderTryEnd;
        private Label renderHandler;

        HookInjector(MethodVisitor next, HookKind kind, String descriptor) {
            super(Opcodes.ASM9, next);
            this.kind = kind;
            this.descriptor = descriptor;
        }

        /**
         * True when an input method takes a single event-record object (the 1.21.9+
         * KeyEvent/MouseButtonEvent/CharacterEvent model) rather than primitives — i.e.
         * the first parameter is a reference type. Lets one HookKind cover both eras.
         */
        private boolean eventShape() {
            return descriptor.length() > 1 && descriptor.charAt(1) == 'L';
        }

        @Override
        public void visitCode() {
            super.visitCode();
            switch (kind) {
                case CLIENT_TICK -> super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, "onClientTick",
                        "()V", false);
                case RENDER_OVERLAY -> {
                    // Capture (this, gfx, mouseX, mouseY) at entry (locals are live
                    // here); the tail can't load them because render() chops its
                    // locals at return. mouseX/mouseY are already GUI-scaled.
                    loadThis();
                    super.visitVarInsn(Opcodes.ALOAD, 1); // GuiGraphics
                    super.visitVarInsn(Opcodes.ILOAD, 2); // mouseX
                    super.visitVarInsn(Opcodes.ILOAD, 3); // mouseY
                    super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, "onRenderEnter",
                            "(Ljava/lang/Object;Ljava/lang/Object;II)V", false);
                    // Open a catch-all over the original body so onRenderExit runs even when
                    // render() exits by THROWING (the normal path still calls it before each
                    // RETURN, in visitInsn). Registered last → lowest priority, so the game's
                    // own handlers still win for their own exceptions; closed + emitted at the
                    // method tail in visitMaxs.
                    renderTryStart = new Label();
                    renderTryEnd = new Label();
                    renderHandler = new Label();
                    super.visitTryCatchBlock(renderTryStart, renderTryEnd, renderHandler, null);
                    super.visitLabel(renderTryStart);
                }
                case MOUSE_CLICK -> {
                    if (eventShape()) { // mouseClicked(MouseButtonEvent, boolean)
                        eventGuard("onMouseClickEvent");
                    } else {
                        consumeGuard("onMouseClick", "(Ljava/lang/Object;DDI)Z", () -> {
                            loadThis();
                            super.visitVarInsn(Opcodes.DLOAD, 1); // mouseX
                            super.visitVarInsn(Opcodes.DLOAD, 3); // mouseY
                            super.visitVarInsn(Opcodes.ILOAD, 5); // button
                        });
                    }
                }
                case MOUSE_SCROLL -> consumeGuard("onMouseScroll", "(Ljava/lang/Object;DDDD)Z", () -> {
                    loadThis();
                    super.visitVarInsn(Opcodes.DLOAD, 1); // mouseX
                    super.visitVarInsn(Opcodes.DLOAD, 3); // mouseY
                    super.visitVarInsn(Opcodes.DLOAD, 5); // scrollX
                    super.visitVarInsn(Opcodes.DLOAD, 7); // scrollY
                });
                case KEY_PRESS -> {
                    if (eventShape()) { // keyPressed(KeyEvent)
                        eventGuard("onKeyPressEvent");
                    } else {
                        consumeGuard("onKeyPress", "(Ljava/lang/Object;III)Z", () -> {
                            loadThis();
                            super.visitVarInsn(Opcodes.ILOAD, 1); // keyCode
                            super.visitVarInsn(Opcodes.ILOAD, 2); // scanCode
                            super.visitVarInsn(Opcodes.ILOAD, 3); // modifiers
                        });
                    }
                }
                case CHAR_TYPED -> {
                    if (eventShape()) { // charTyped(CharacterEvent)
                        eventGuard("onCharTypedEvent");
                    } else {
                        consumeGuard("onCharTyped", "(Ljava/lang/Object;CI)Z", () -> {
                            loadThis();
                            super.visitVarInsn(Opcodes.ILOAD, 1); // codePoint (char)
                            super.visitVarInsn(Opcodes.ILOAD, 2); // modifiers
                        });
                    }
                }
                default -> {
                    // RENDER_OVERLAY injects at the tail, in visitInsn.
                }
            }
        }

        @Override
        public void visitInsn(int opcode) {
            if (kind == HookKind.RENDER_OVERLAY && opcode == Opcodes.RETURN) {
                // No locals are loaded here — render() may have chopped them. The
                // overlay draws from the (this, gfx) captured at entry.
                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, "onRenderExit", "()V", false);
            }
            super.visitInsn(opcode);
        }

        @Override
        public void visitMaxs(int maxStack, int maxLocals) {
            if (kind == HookKind.RENDER_OVERLAY && renderHandler != null) {
                // Close the protected region (just past the last original instruction) and
                // emit the catch-all: call onRenderExit, then rethrow the in-flight throwable.
                super.visitLabel(renderTryEnd);
                super.visitLabel(renderHandler);
                // The handler runs under COMPUTE_MAXS, which does NOT compute stackmap frames,
                // so we emit one by hand. We declare ZERO locals (numLocal=0): the handler reads
                // no local, only the operand stack, so an empty-locals frame is assignable from
                // the body's state at EVERY throw point regardless of how the obfuscated render()
                // reuses its local slots — the verifier-safe choice (a typed-locals frame could
                // mismatch a reused slot and VerifyError at class load). The stack holds the
                // single thrown Throwable.
                super.visitFrame(Opcodes.F_FULL, 0, null, 1,
                        new Object[] {"java/lang/Throwable"});
                super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, "onRenderExit", "()V", false);
                super.visitInsn(Opcodes.ATHROW);
            }
            super.visitMaxs(maxStack, maxLocals);
        }

        private void loadThis() {
            super.visitVarInsn(Opcodes.ALOAD, 0);
        }

        /**
         * Consume guard for the 1.21.9+ event model: push {@code (this, event)} and call
         * a {@code boolean (Object,Object)} hook that reads the values back off the record.
         */
        private void eventGuard(String hookName) {
            consumeGuard(hookName, "(Ljava/lang/Object;Ljava/lang/Object;)Z", () -> {
                loadThis();
                super.visitVarInsn(Opcodes.ALOAD, 1); // the event record (KeyEvent/MouseButtonEvent/CharacterEvent)
            });
        }

        /**
         * Inject {@code if (hook(args)) return true;} at entry: push the args, call
         * the boolean hook, and on a true result return true; otherwise fall through
         * to the original body (a continuation labelled with an {@code F_SAME} frame).
         */
        private void consumeGuard(String hookName, String descriptor, Runnable pushArgs) {
            pushArgs.run();
            super.visitMethodInsn(Opcodes.INVOKESTATIC, HOOKS, hookName, descriptor, false);
            Label original = new Label();
            super.visitJumpInsn(Opcodes.IFEQ, original);
            super.visitInsn(Opcodes.ICONST_1);
            super.visitInsn(Opcodes.IRETURN);
            super.visitLabel(original);
            super.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
        }
    }
}
