package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

/**
 * TEXTURE_ICONS capability adapter: decodes PNG icons into runtime GUI textures and blits them.
 * Best-effort and self-gating — {@link #registerIconTexture} and {@link #blitIcon} short-circuit
 * on {@code supports(TEXTURE_ICONS)} before touching a binding and isolate failures in their own
 * {@code catch(Throwable)}, so a degradable cosmetic never disables the overlay. Owns the cached
 * textured-GUI render function (moved off the monolith) and era-branches on
 * {@link MemberRef#TEXTURE_SET_FILTER} and {@link MemberRef#RENDER_PIPELINES_GUI_TEXTURED}
 * ({@code has(...)}). Reaches the CORE client handle through the shared bindings (always
 * resolved when the bridge is ready).
 */
public final class IconOps {

    private final MinecraftBindings bindings;

    private volatile Object guiTexturedFn;

    public IconOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    public boolean supportsTextureIcons() {
        return bindings.supports(Capability.TEXTURE_ICONS);
    }

    /**
     * Decode {@code png}, register it as a runtime GUI texture under
     * {@code loontail_net:<id>} (linear-filtered for smooth scaling) and return its
     * {@code ResourceLocation}, or {@code null} on any failure. Must run on the render
     * thread (it touches the texture manager / GL).
     */
    public Object registerIconTexture(String id, byte[] png) {
        if (!bindings.supports(Capability.TEXTURE_ICONS)) {
            return null;
        }
        try {
            Object nativeImage;
            try (java.io.InputStream input = new java.io.ByteArrayInputStream(png)) {
                nativeImage = bindings.method(MemberRef.NATIVE_IMAGE_READ).invoke(null, input);
            }
            Object texture = newDynamicTexture(id, nativeImage);
            if (bindings.has(MemberRef.TEXTURE_SET_FILTER)) {
                // Linear filtering for smooth scaling. Removed in 1.21.11 (GpuSampler era):
                // skipped there, so icons still register and draw, just nearest-filtered.
                bindings.method(MemberRef.TEXTURE_SET_FILTER).invoke(texture, true, false);
            }
            Object location = bindings.method(MemberRef.RESOURCE_LOCATION_OF).invoke(null, "loontail_net", id);
            Object textureManager = bindings.method(MemberRef.MINECRAFT_TEXTURE_MANAGER).invoke(minecraft());
            bindings.method(MemberRef.TEXTURE_MANAGER_REGISTER).invoke(textureManager, location, texture);
            return location;
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("registerIconTexture(" + id + ") failed: " + failure);
            return null;
        }
    }

    private Object minecraft() throws Exception {
        return bindings.method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
    }

    /**
     * Construct a {@code DynamicTexture} around {@code nativeImage}, picking the constructor
     * the running version declares: {@code (NativeImage)} on 1.21.4, or {@code (Supplier<String>,
     * NativeImage)} (a debug-label supplier) on 1.21.5 and newer.
     */
    private Object newDynamicTexture(String id, Object nativeImage) throws ReflectiveOperationException {
        Class<?> dynamicTexture = bindings.type(MemberRef.DYNAMIC_TEXTURE_CLASS);
        Class<?> imageType = nativeImage.getClass();
        try {
            java.lang.reflect.Constructor<?> labelled =
                    dynamicTexture.getDeclaredConstructor(java.util.function.Supplier.class, imageType);
            labelled.setAccessible(true);
            java.util.function.Supplier<String> label = () -> "loontail_net/" + id;
            return labelled.newInstance(label, nativeImage);
        } catch (NoSuchMethodException legacy) {
            java.lang.reflect.Constructor<?> bare = dynamicTexture.getDeclaredConstructor(imageType);
            bare.setAccessible(true);
            return bare.newInstance(nativeImage);
        }
    }

    /**
     * Blit a registered icon texture at (x,y), scaling the whole {@code textureSize}²
     * source down to {@code size}², multiplied by ARGB {@code color}. Uses the blit
     * overload with an explicit source region so the icon is scaled, not cropped.
     */
    public void blitIcon(Object guiGraphics, Object location, int x, int y, int size, int textureSize,
                         int color) {
        if (location == null || !bindings.supports(Capability.TEXTURE_ICONS)) {
            return;
        }
        // Degrade like the other texture-icon calls (registerIconTexture/drawFace): a blit failure
        // drops only this icon, it must NOT propagate to the overlay's render catch — that would
        // call fail() and permanently disable the whole overlay over a degradable cosmetic.
        try {
            // blit(program, atlas, x, y, uOffset, vOffset, destW, destH, regionW, regionH, texW, texH, color).
            // The first arg selects the textured-GUI render program: a RenderPipeline field on 1.21.6+,
            // or a Function<ResourceLocation,RenderType> built from RenderType.guiTextured before that.
            Object program = bindings.has(MemberRef.RENDER_PIPELINES_GUI_TEXTURED)
                    ? bindings.field(MemberRef.RENDER_PIPELINES_GUI_TEXTURED).get(null)
                    : guiTexturedFn();
            bindings.method(MemberRef.GUI_BLIT).invoke(guiGraphics, program, location,
                    x, y, 0.0f, 0.0f, size, size, textureSize, textureSize, textureSize, textureSize, color);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("blitIcon failed: " + failure);
        }
    }

    /**
     * The {@code Function<ResourceLocation,RenderType>} that {@code GuiGraphics.blit}
     * needs — built once as a real lambda that reflectively calls
     * {@code RenderType.guiTextured} (we can't name the obfuscated type in source).
     */
    private Object guiTexturedFn() {
        Object cached = guiTexturedFn;
        if (cached == null) {
            java.lang.reflect.Method guiTextured = bindings.method(MemberRef.RENDER_TYPE_GUI_TEXTURED);
            cached = (java.util.function.Function<Object, Object>) location -> {
                try {
                    return guiTextured.invoke(null, location);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(failure);
                }
            };
            guiTexturedFn = cached;
        }
        return cached;
    }
}
