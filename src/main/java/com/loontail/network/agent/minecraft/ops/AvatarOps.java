package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AVATARS capability adapter: draws player skin faces in rows and the identity header.
 * Best-effort and self-gating — every entry point short-circuits on {@code supports(AVATARS)}
 * before touching a binding and isolates a reflective failure in its own {@code catch(Throwable)},
 * so a missing skin never disturbs the overlay. Owns the per-key skin-supplier cache (moved off
 * the monolith) for the 1.21.9+ async lookup, era-branched on {@link MemberRef#SKIN_CREATE_LOOKUP}
 * ({@code has(...)}) against the pre-1.21.9 synchronous skin. Reaches the CORE client handle
 * through the shared bindings (always resolved when the bridge is ready).
 */
public final class AvatarOps {

    private final MinecraftBindings bindings;

    /** Per-key cached skin suppliers for the 1.21.9+ async lookup (see {@link #resolveSkin}). */
    private final Map<Object, Object> skinSuppliers = new ConcurrentHashMap<>();
    private static final Object SELF_SKIN_KEY = new Object();

    public AvatarOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    /** Draw a player's skin face. No-op (silent) if avatars are unavailable. */
    public void drawFace(Object guiGraphics, UUID uuid, String name, int x, int y, int size) {
        if (!bindings.supports(Capability.AVATARS) || uuid == null) {
            return;
        }
        try {
            Object gameProfile = bindings.constructor(MemberRef.GAME_PROFILE_CTOR)
                    .newInstance(uuid, name == null ? "" : name);
            drawSkinFace(guiGraphics, gameProfile, uuid, x, y, size);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("drawFace failed: " + failure);
        }
    }

    /** Draw the local player's own skin face. */
    public void drawSelfFace(Object guiGraphics, int x, int y, int size) {
        if (!bindings.supports(Capability.AVATARS)) {
            return;
        }
        try {
            Object gameProfile = bindings.method(MemberRef.MINECRAFT_GAME_PROFILE).invoke(minecraft());
            drawSkinFace(guiGraphics, gameProfile, SELF_SKIN_KEY, x, y, size);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("drawSelfFace failed: " + failure);
        }
    }

    private Object minecraft() throws Exception {
        return bindings.method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
    }

    private void drawSkinFace(Object guiGraphics, Object gameProfile, Object cacheKey, int x, int y, int size)
            throws Exception {
        Object skin = resolveSkin(gameProfile, cacheKey);
        if (skin != null) {
            bindings.method(MemberRef.FACE_DRAW).invoke(null, guiGraphics, skin, x, y, size);
        }
    }

    /**
     * The {@code PlayerSkin} for {@code gameProfile}. Pre-1.21.9 this is the synchronous
     * {@code SkinManager.getInsecureSkin}. From 1.21.9 that was removed and skin loading is
     * async: {@code createLookup} returns a {@code Supplier<PlayerSkin>} that yields a default
     * skin until the real one loads, so it never blocks and never returns null. The supplier is
     * cached per key so the lookup is kicked off once, not every frame.
     */
    private Object resolveSkin(Object gameProfile, Object cacheKey) throws Exception {
        Object skinManager = bindings.method(MemberRef.MINECRAFT_SKIN_MANAGER).invoke(minecraft());
        if (!bindings.has(MemberRef.SKIN_CREATE_LOOKUP)) {
            return bindings.method(MemberRef.SKIN_GET_INSECURE).invoke(skinManager, gameProfile);
        }
        Object supplier = skinSuppliers.get(cacheKey);
        if (supplier == null) {
            supplier = bindings.method(MemberRef.SKIN_CREATE_LOOKUP).invoke(skinManager, gameProfile, false);
            if (supplier == null) {
                return null;
            }
            skinSuppliers.put(cacheKey, supplier);
        }
        return ((java.util.function.Supplier<?>) supplier).get();
    }
}
