package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.minecraft.Mappings;
import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.ModernProfile;
import com.loontail.network.agent.minecraft.version.VersionProfile;
import com.loontail.network.agent.test.Assert;
import com.loontail.network.agent.test.SkipException;
import com.loontail.network.agent.test.TestEnv;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * Verifies {@link Hooks#targets} turns the profile's hooks into a correct obfuscated
 * target map against the real {@link TestEnv#BASELINE} mappings: the expected classes
 * are instrumented, every injected descriptor is well-formed, and the return type
 * matches the {@link HookKind} (input guards return {@code Z}, render/tick {@code V}).
 */
public final class HookTargetsTest {

    public static void run() {
        Path gameDir = TestEnv.gameDir();
        if (gameDir == null) {
            throw new SkipException("no " + TestEnv.BASELINE + " client.txt found");
        }
        VersionProfile profile = new ModernProfile();
        Mappings.Loaded loaded = Mappings.load(gameDir, TestEnv.BASELINE, profile.mappedClasses());
        if (!loaded.usable()) {
            throw new SkipException("mappings unavailable for " + TestEnv.BASELINE);
        }
        Mappings mappings = loaded.mappings();

        Map<String, List<ScreenTransformer.Hook>> targets = Hooks.targets(mappings, profile.hooks());
        Assert.isTrue(!targets.isEmpty(), "targets resolved");

        String screen = internal(mappings, "net.minecraft.client.gui.screens.Screen");
        String titleScreen = internal(mappings, "net.minecraft.client.gui.screens.TitleScreen");
        String minecraft = internal(mappings, "net.minecraft.client.Minecraft");
        Assert.isTrue(targets.containsKey(screen), "Screen is instrumented");
        Assert.isTrue(targets.containsKey(titleScreen), "TitleScreen is instrumented");
        Assert.isTrue(targets.containsKey(minecraft), "Minecraft is instrumented (client tick)");

        for (Map.Entry<String, List<ScreenTransformer.Hook>> entry : targets.entrySet()) {
            for (ScreenTransformer.Hook hook : entry.getValue()) {
                Assert.notNull(hook.name(), "hook has an obfuscated method name");
                Assert.isTrue(hook.name() != null && !hook.name().isEmpty(), "hook name non-empty");
                String descriptor = hook.descriptor();
                int close = descriptor.indexOf(')');
                Assert.isTrue(descriptor.startsWith("(") && close > 0,
                        "descriptor is well-formed: " + descriptor);
                String returnType = descriptor.substring(close + 1);
                switch (hook.kind()) {
                    case MOUSE_CLICK, MOUSE_SCROLL, KEY_PRESS, CHAR_TYPED ->
                            Assert.equals("Z", returnType, hook.kind() + " guard returns boolean");
                    default -> Assert.equals("V", returnType, hook.kind() + " hook returns void");
                }
            }
        }

        boolean tickHook = targets.getOrDefault(minecraft, List.of()).stream()
                .anyMatch(hook -> hook.kind() == HookKind.CLIENT_TICK);
        Assert.isTrue(tickHook, "Minecraft carries the CLIENT_TICK hook");

        boolean renderHook = targets.getOrDefault(screen, List.of()).stream()
                .anyMatch(hook -> hook.kind() == HookKind.RENDER_OVERLAY);
        Assert.isTrue(renderHook, "Screen carries the RENDER_OVERLAY hook");
    }

    private static String internal(Mappings mappings, String mojClass) {
        return mappings.obfClass(mojClass).replace('.', '/');
    }
}
