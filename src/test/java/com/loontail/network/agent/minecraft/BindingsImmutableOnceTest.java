package com.loontail.network.agent.minecraft;

import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.FeatureGroup;
import com.loontail.network.agent.minecraft.version.MemberRef;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins that {@link MinecraftBindings} is immutable once built: the {@code of(...)} factory
 * copies the handle map and the ready-group set, so mutating either input after construction
 * cannot change what the bindings report. Guards the W6 capability-adapter split, which relies
 * on a resolved binding snapshot that never shifts under it.
 */
class BindingsImmutableOnceTest {

    @Test
    void mutatingInputMapAfterBuildDoesNotChangeBindings() {
        Map<MemberRef, Object> handles = new EnumMap<>(MemberRef.class);
        handles.put(MemberRef.SCREEN_WIDTH, new Object());
        EnumSet<FeatureGroup> ready = EnumSet.of(FeatureGroup.CORE);

        MinecraftBindings bindings = MinecraftBindings.of(handles, ready);
        assertTrue(bindings.has(MemberRef.SCREEN_WIDTH));
        assertFalse(bindings.has(MemberRef.GUI_FILL));

        handles.put(MemberRef.GUI_FILL, new Object());
        handles.remove(MemberRef.SCREEN_WIDTH);

        assertTrue(bindings.has(MemberRef.SCREEN_WIDTH), "added handle must not leak into bindings");
        assertFalse(bindings.has(MemberRef.GUI_FILL), "post-build map insert must not leak into bindings");
    }

    @Test
    void mutatingInputGroupSetAfterBuildDoesNotChangeSupports() {
        Map<MemberRef, Object> handles = new EnumMap<>(MemberRef.class);
        EnumSet<FeatureGroup> ready = EnumSet.of(FeatureGroup.CORE);

        MinecraftBindings bindings = MinecraftBindings.of(handles, ready);
        assertTrue(bindings.supports(Capability.IN_GAME_UI));
        assertFalse(bindings.supports(Capability.AVATARS));

        ready.add(FeatureGroup.AVATARS);
        ready.remove(FeatureGroup.CORE);

        assertTrue(bindings.supports(Capability.IN_GAME_UI), "removed group must not drop out of bindings");
        assertFalse(bindings.supports(Capability.AVATARS), "post-build group add must not leak into bindings");
    }
}
