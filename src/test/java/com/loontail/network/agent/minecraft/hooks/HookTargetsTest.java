package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.minecraft.version.loader.LoaderNaming;

import com.loontail.network.agent.minecraft.MappingProvider;
import com.loontail.network.agent.minecraft.MappingTable;
import com.loontail.network.agent.minecraft.version.HookKind;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.agent.minecraft.version.profiles.Profile_1_20_2;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.test.TestEnv;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Verifies {@link Hooks#targets} turns the profile's hooks into a correct obfuscated
 * target map against the real {@link TestEnv#BASELINE} mappings: the expected classes
 * are instrumented, every injected descriptor is well-formed, and the return type
 * matches the {@link HookKind} (input guards return {@code Z}, render/tick {@code V}).
 *
 * <p>Pins the RENDER_OVERLAY target to the actual instrumented method, {@code render}
 * (NOT {@code renderBackground}; {@code extractRenderState} on the 26.x profile),
 * resolved on BOTH {@code Screen} and {@code TitleScreen} — the override's obfuscated
 * name comes from the base {@code Screen} member table, so both carry the same name.
 */
@Tag("contract")
class HookTargetsTest {

    private static final String SCREEN = "net.minecraft.client.gui.screens.Screen";
    private static final String TITLE_SCREEN = "net.minecraft.client.gui.screens.TitleScreen";
    private static final String GUI_GRAPHICS = "net.minecraft.client.gui.GuiGraphics";
    private static final String RENDER_SIGNATURE = "render(" + GUI_GRAPHICS + ",int,int,float)";

    @Test
    void resolvesHookTargetsAgainstTheBaselineMappings() {
        Path gameDir = TestEnv.gameDir();
        if (gameDir == null) {
            Assumptions.abort("no " + TestEnv.BASELINE + " client.txt found");
        }
        VersionProfile profile = new Profile_1_20_2();
        MappingProvider.Loaded loaded =
                MappingProvider.load(gameDir, TestEnv.BASELINE, profile.mappedClasses());
        if (!loaded.usable()) {
            Assumptions.abort("mappings unavailable for " + TestEnv.BASELINE);
        }
        LoaderNaming mappings = loaded.table();

        Map<String, List<ScreenTransformer.Hook>> targets = Hooks.targets(mappings, profile.hooks());
        assertTrue(!targets.isEmpty(), "targets resolved");

        String screen = internal(mappings, SCREEN);
        String titleScreen = internal(mappings, TITLE_SCREEN);
        String minecraft = internal(mappings, "net.minecraft.client.Minecraft");
        assertTrue(targets.containsKey(screen), "Screen is instrumented");
        assertTrue(targets.containsKey(titleScreen), "TitleScreen is instrumented");
        assertTrue(targets.containsKey(minecraft), "Minecraft is instrumented (client tick)");

        for (Map.Entry<String, List<ScreenTransformer.Hook>> entry : targets.entrySet()) {
            for (ScreenTransformer.Hook hook : entry.getValue()) {
                assertNotNull(hook.name(), "hook has an obfuscated method name");
                assertTrue(hook.name() != null && !hook.name().isEmpty(), "hook name non-empty");
                String descriptor = hook.descriptor();
                int close = descriptor.indexOf(')');
                assertTrue(descriptor.startsWith("(") && close > 0,
                        "descriptor is well-formed: " + descriptor);
                String returnType = descriptor.substring(close + 1);
                switch (hook.kind()) {
                    case MOUSE_CLICK, MOUSE_SCROLL, KEY_PRESS, CHAR_TYPED ->
                            assertEquals("Z", returnType, hook.kind() + " guard returns boolean");
                    default -> assertEquals("V", returnType, hook.kind() + " hook returns void");
                }
            }
        }

        boolean tickHook = targets.getOrDefault(minecraft, List.of()).stream()
                .anyMatch(hook -> hook.kind() == HookKind.CLIENT_TICK);
        assertTrue(tickHook, "Minecraft carries the CLIENT_TICK hook");

        // The instrumented render method is `render` (NOT `renderBackground`;
        // `extractRenderState` on the 26.x profile). Its obfuscated name is declared on the
        // base Screen table, and TitleScreen's override is hooked under that same name.
        String renderObf = mappings.runtimeMethod(SCREEN, RENDER_SIGNATURE);
        assertTrue(renderObf != null && !renderObf.isEmpty(),
                "Screen.render resolves to an obfuscated name");
        String renderDescriptor = "(L" + internal(mappings, GUI_GRAPHICS) + ";IIF)V";

        assertRenderOverlayHook(targets, screen, renderObf, renderDescriptor, "Screen");
        assertRenderOverlayHook(targets, titleScreen, renderObf, renderDescriptor, "TitleScreen");
    }

    /**
     * Assert the class carries exactly one RENDER_OVERLAY hook and that it targets the
     * resolved obfuscated {@code render} name + descriptor (so a future change can't silently
     * retarget the overlay onto a different method or drop the Screen/TitleScreen pairing).
     */
    private static void assertRenderOverlayHook(Map<String, List<ScreenTransformer.Hook>> targets,
                                                String internalClass, String expectedRenderObf,
                                                String expectedDescriptor, String label) {
        List<ScreenTransformer.Hook> renderHooks = targets.getOrDefault(internalClass, List.of()).stream()
                .filter(hook -> hook.kind() == HookKind.RENDER_OVERLAY)
                .toList();
        assertEquals(1, renderHooks.size(), label + " carries exactly one RENDER_OVERLAY hook");
        ScreenTransformer.Hook renderHook = renderHooks.get(0);
        assertEquals(expectedRenderObf, renderHook.name(),
                label + " RENDER_OVERLAY targets the obfuscated render() name");
        assertEquals(expectedDescriptor, renderHook.descriptor(),
                label + " RENDER_OVERLAY descriptor is render(GuiGraphics,int,int,float)V");
    }

    private static String internal(LoaderNaming mappings, String mojClass) {
        return mappings.runtimeClass(mojClass).replace('.', '/');
    }
}
