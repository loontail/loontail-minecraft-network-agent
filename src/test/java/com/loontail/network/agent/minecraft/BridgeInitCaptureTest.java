package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.hooks.HookDispatcher;
import com.loontail.network.agent.minecraft.hooks.LoontailHooks;
import com.loontail.network.agent.minecraft.version.Capability;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins where bridge-init is owned after W6-T04: the loader source is the FIRST transform/render-enter
 * callback that carries a Minecraft object (the {@code screen}), not a per-frame re-check, and the bind
 * is one-shot. Driven entirely through the public {@link LoontailHooks} static surface (the real path
 * the injected {@code INVOKESTATIC} takes), with a recording {@link McClient}.
 *
 * <p>Restated invariant (ADR-0017): init occurs at the first hook callback carrying an MC object;
 * readiness is consumed by a pending-ready handle ({@code isReady()}), not re-checked per frame. This
 * test does NOT assert frame-coupling is "fixed" — only the loader-source and bind-once contract.
 */
class BridgeInitCaptureTest {

    @Test
    void loaderCapturedFromFirstRenderEnterScreensLoader() {
        RecordingClient bridge = new RecordingClient();
        LoontailHooks.setSink(new HookDispatcher(null, bridge));

        ScreenLoader screenLoader = new ScreenLoader();
        Object screen = newScreen(screenLoader, "loontail$Screen$A");

        LoontailHooks.onRenderEnter(screen, new Object(), 0, 0);
        LoontailHooks.onRenderExit();

        assertEquals(1, bridge.tryInitLoaders.size(),
                "the first render-enter must drive tryInit exactly once");
        assertSame(screen.getClass().getClassLoader(), bridge.tryInitLoaders.get(0),
                "the loader must come from the render-enter screen object (Minecraft's own loader)");
        assertSame(screenLoader, bridge.tryInitLoaders.get(0),
                "the captured loader is the screen's class loader, not the test/dispatcher loader");
    }

    @Test
    void bindOnceSecondRenderEnterDoesNotReinit() {
        RecordingClient bridge = new RecordingClient();
        LoontailHooks.setSink(new HookDispatcher(null, bridge));

        Object firstScreen = newScreen(new ScreenLoader(), "loontail$Screen$B");
        LoontailHooks.onRenderEnter(firstScreen, new Object(), 0, 0);
        LoontailHooks.onRenderExit();

        // A second, distinct render pass with a DIFFERENT screen (different loader) must NOT re-init:
        // the bridge binds once at the first MC-carrying callback and is consumed thereafter.
        Object secondScreen = newScreen(new ScreenLoader(), "loontail$Screen$C");
        LoontailHooks.onRenderEnter(secondScreen, new Object(), 0, 0);
        LoontailHooks.onRenderExit();

        assertEquals(1, bridge.tryInitLoaders.size(),
                "bind-once: a later render-enter must not re-drive tryInit");
        assertSame(firstScreen.getClass().getClassLoader(), bridge.tryInitLoaders.get(0),
                "the single bind used the FIRST render-enter's loader");
    }

    @Test
    void clientTickCarriesNoLoaderAndDoesNotDriveInit() {
        RecordingClient bridge = new RecordingClient();
        LoontailHooks.setSink(new HookDispatcher(null, bridge));

        // onClientTick() is ()V — it carries no MC object/loader, so it can never be the init trigger
        // (a wave wiring init there would NPE / never bind). It must leave the bridge unbound.
        LoontailHooks.onClientTick();
        LoontailHooks.onClientTick();

        assertTrue(bridge.tryInitLoaders.isEmpty(),
                "onClientTick must not drive bridge-init (no loader is available there)");
    }

    /** A fresh, identifiable class loader so a synthesized screen's loader is distinct from the test's. */
    private static final class ScreenLoader extends ClassLoader {
        ScreenLoader() {
            super(BridgeInitCaptureTest.class.getClassLoader());
        }

        Class<?> define(String binaryName, byte[] bytes) {
            return defineClass(binaryName, bytes, 0, bytes.length);
        }
    }

    /** Instantiate a trivial public class with the given binary name, loaded by {@code loader}. */
    private static Object newScreen(ScreenLoader loader, String binaryName) {
        try {
            Class<?> type = loader.define(binaryName, screenBytes(binaryName));
            return type.getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("could not synthesize screen " + binaryName, failure);
        }
    }

    /** A minimal {@code public class <name> { public <name>() {} }} with a default constructor. */
    private static byte[] screenBytes(String binaryName) {
        String internalName = binaryName.replace('.', '/');
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, internalName, null,
                "java/lang/Object", null);
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * Records each loader handed to {@link #tryInit}; every other {@link McClient} method is
     * unreachable in this test (the dispatcher only drives init + nesting) and throws if touched.
     */
    private static final class RecordingClient implements McClient {

        final List<ClassLoader> tryInitLoaders = new ArrayList<>();

        @Override
        public boolean tryInit(ClassLoader minecraftLoader) {
            tryInitLoaders.add(minecraftLoader);
            return true;
        }

        @Override
        public boolean isReady() {
            return !tryInitLoaders.isEmpty();
        }

        @Override
        public boolean supports(Capability capability) {
            return false;
        }

        private static UnsupportedOperationException notUsed() {
            return new UnsupportedOperationException("not exercised by BridgeInitCaptureTest");
        }

        @Override
        public Object minecraft() {
            throw notUsed();
        }

        @Override
        public Object currentFont() {
            throw notUsed();
        }

        @Override
        public void execute(Object minecraft, Runnable task) {
            throw notUsed();
        }

        @Override
        public int screenWidth(Object screen) {
            throw notUsed();
        }

        @Override
        public int screenHeight(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean isTitleScreen(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean isPauseScreen(Object screen) {
            throw notUsed();
        }

        @Override
        public boolean supportsInputEvents() {
            throw notUsed();
        }

        @Override
        public int keyEventCode(Object keyEvent) {
            throw notUsed();
        }

        @Override
        public double mouseEventX(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public double mouseEventY(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public int mouseEventButton(Object mouseEvent) {
            throw notUsed();
        }

        @Override
        public int charEventCodepoint(Object charEvent) {
            throw notUsed();
        }

        @Override
        public void fill(Object guiGraphics, int left, int top, int right, int bottom, int color) {
            throw notUsed();
        }

        @Override
        public void drawString(Object guiGraphics, Object font, String text, int x, int y, int color,
                               boolean shadow) {
            throw notUsed();
        }

        @Override
        public int fontWidth(Object font, String text) {
            throw notUsed();
        }

        @Override
        public void enableScissor(Object guiGraphics, int left, int top, int right, int bottom) {
            throw notUsed();
        }

        @Override
        public void disableScissor(Object guiGraphics) {
            throw notUsed();
        }

        @Override
        public void pushZ(Object guiGraphics, double z) {
            throw notUsed();
        }

        @Override
        public void popZ(Object guiGraphics) {
            throw notUsed();
        }

        @Override
        public boolean supportsTextureIcons() {
            throw notUsed();
        }

        @Override
        public Object registerIconTexture(String id, byte[] png) {
            throw notUsed();
        }

        @Override
        public void blitIcon(Object guiGraphics, Object location, int x, int y, int size,
                             int textureSize, int color) {
            throw notUsed();
        }

        @Override
        public void toast(Object minecraft, String title, String body) {
            throw notUsed();
        }

        @Override
        public void playClick() {
            throw notUsed();
        }

        @Override
        public void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size) {
            throw notUsed();
        }

        @Override
        public void drawSelfFace(Object guiGraphics, int x, int y, int size) {
            throw notUsed();
        }

        @Override
        public Object singleplayerServer(Object minecraft) {
            throw notUsed();
        }

        @Override
        public boolean serverIsPublished(Object server) {
            throw notUsed();
        }

        @Override
        public int serverPort(Object server) {
            throw notUsed();
        }

        @Override
        public boolean inWorldReady(Object minecraft) {
            throw notUsed();
        }

        @Override
        public boolean inWorld(Object minecraft) {
            throw notUsed();
        }

        @Override
        public boolean publishToLan(Object server, boolean allowCommands) {
            throw notUsed();
        }

        @Override
        public void setServerOnlineMode(Object server, boolean online) {
            throw notUsed();
        }

        @Override
        public List<String[]> worldPlayers(Object server) {
            throw notUsed();
        }

        @Override
        public boolean cheatsAllowed(Object server) {
            throw notUsed();
        }

        @Override
        public void setCheatsAllowed(Object server, boolean allow) {
            throw notUsed();
        }

        @Override
        public void setPlayerOp(Object server, String uuid, boolean op) {
            throw notUsed();
        }

        @Override
        public void kickPlayer(Object server, String uuid, String reason) {
            throw notUsed();
        }

        @Override
        public void connectToServer(String address) {
            throw notUsed();
        }

        @Override
        public void requestLeaveWithSave() {
            throw notUsed();
        }
    }
}
