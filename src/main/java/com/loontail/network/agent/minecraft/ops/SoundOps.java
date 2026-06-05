package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

/**
 * SOUND capability adapter: plays the vanilla UI button-click sound. Best-effort and
 * self-gating — short-circuits on {@code supports(SOUND)} before touching any binding,
 * and isolates a reflective failure in its own {@code catch(Throwable)} so a missing
 * sound never disturbs the overlay (it just stays silent). Reaches the CORE client
 * handle through the shared bindings (the {@code minecraft()} instance), which is always
 * resolved when the bridge is ready.
 */
public final class SoundOps {

    private final MinecraftBindings bindings;

    public SoundOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    /** Play the vanilla UI button-click sound. Best-effort; silent if unavailable. */
    public void playClick() {
        if (!bindings.supports(Capability.SOUND)) {
            return;
        }
        try {
            Object minecraft = bindings.method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
            Object soundEvent = bindings.field(MemberRef.SOUND_UI_BUTTON_CLICK).get(null);
            Object sound = bindings.method(MemberRef.SIMPLE_SOUND_FOR_UI).invoke(null, soundEvent, 1.0f);
            Object soundManager = bindings.method(MemberRef.MINECRAFT_SOUND_MANAGER).invoke(minecraft);
            bindings.method(MemberRef.SOUND_MANAGER_PLAY).invoke(soundManager, sound);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("playClick failed: " + failure);
        }
    }
}
