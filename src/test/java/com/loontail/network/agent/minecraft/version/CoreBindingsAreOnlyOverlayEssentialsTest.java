package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.test.Assert;

import java.util.EnumSet;

/**
 * Locks the {@link FeatureGroup#CORE} surface to exactly the immediate-mode overlay
 * essentials. CORE failures are non-degrading (they disable the whole in-game UI), so
 * a dead binding in CORE makes the UI hostage to drift in a member nothing live uses —
 * which is precisely how the native {@code Button}/{@code EditBox}/widget keys behaved
 * before they were removed. This guard fails if any binding outside the documented set
 * is marked CORE (or an essential is dropped), forcing the change to be deliberate.
 */
public final class CoreBindingsAreOnlyOverlayEssentialsTest {

    public static void run() {
        EnumSet<MemberRef> core = EnumSet.noneOf(MemberRef.class);
        for (MemberBinding binding : new ModernProfile().bindings()) {
            if (binding.group() == FeatureGroup.CORE) {
                core.add(binding.ref());
            }
        }

        EnumSet<MemberRef> expected = EnumSet.of(
                MemberRef.TITLE_SCREEN_CLASS, MemberRef.PAUSE_SCREEN_CLASS,
                MemberRef.MINECRAFT_GET_INSTANCE, MemberRef.MINECRAFT_EXECUTE,
                MemberRef.MINECRAFT_TOAST_MANAGER, MemberRef.MINECRAFT_FONT,
                MemberRef.SCREEN_WIDTH, MemberRef.SCREEN_HEIGHT,
                MemberRef.GUI_FILL, MemberRef.GUI_DRAW_STRING,
                MemberRef.GUI_ENABLE_SCISSOR, MemberRef.GUI_DISABLE_SCISSOR,
                MemberRef.GUI_POSE, MemberRef.POSE_PUSH, MemberRef.POSE_POP, MemberRef.POSE_TRANSLATE,
                MemberRef.FONT_WIDTH, MemberRef.COMPONENT_LITERAL,
                MemberRef.TOAST_ADD, MemberRef.TOAST_ID_PERIODIC);

        Assert.equals(expected, core,
                "CORE bindings must be exactly the immediate-mode overlay essentials "
                        + "(no native Button/EditBox/widget keys)");
    }
}
