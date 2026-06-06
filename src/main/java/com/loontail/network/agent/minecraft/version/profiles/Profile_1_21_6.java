package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;

import java.util.ArrayList;
import java.util.List;

import static com.loontail.network.agent.minecraft.version.FeatureGroup.TEXTURE_ICONS;
import static com.loontail.network.agent.minecraft.version.MemberBinding.clazz;
import static com.loontail.network.agent.minecraft.version.MemberBinding.field;
import static com.loontail.network.agent.minecraft.version.MemberBinding.method;

/**
 * Minecraft 1.21.6–1.21.8. Two things drifted from {@link Profile_1_20_2} in 1.21.6, both in
 * drawing:
 *
 * <ul>
 *   <li><b>2D GUI pose.</b> {@code GuiGraphics.pose()} stopped returning the 3D
 *       {@code com.mojang.blaze3d.vertex.PoseStack} and now returns a 2D
 *       {@code org.joml.Matrix3x2fStack} with no Z axis. The overlay's only use of the pose was a
 *       Z-layer raise, which is meaningless in 2D (and the overlay already draws on top, at the
 *       render tail), so {@link #poseBindings()} is dropped and the bridge skips the raise.</li>
 *   <li><b>RenderPipeline textured blit.</b> {@code RenderType.guiTextured} was removed and the
 *       textured-GUI render program is now the static field {@code RenderPipelines.GUI_TEXTURED};
 *       {@code GuiGraphics.blit}'s first parameter changed from a {@code Function} to a
 *       {@code com.mojang.blaze3d.pipeline.RenderPipeline}. {@link #textureIconBindings()} binds
 *       the pipeline field + the RenderPipeline-first blit instead.</li>
 * </ul>
 *
 * <p>Input is still the pre-1.21.9 primitive model, and avatars (sync skin) + operator controls
 * (GameProfile) still resolve here, so everything else is inherited unchanged.
 */
public class Profile_1_21_6 extends Profile_1_20_2 {

    protected static final String RENDER_PIPELINE = "com.mojang.blaze3d.pipeline.RenderPipeline";
    protected static final String RENDER_PIPELINES = "net.minecraft.client.renderer.RenderPipelines";

    @Override
    public String id() {
        return "1.21.6-1.21.8";
    }

    @Override
    public boolean supports(McVersion version) {
        return version.isAtLeast(21, 6) && !version.isAtLeast(21, 9);
    }

    /** 1.21.6+ GUI pose is a 2D {@code Matrix3x2fStack} with no Z layer — drop the pose bindings. */
    @Override
    protected List<MemberBinding> poseBindings() {
        return List.of();
    }

    @Override
    protected List<MemberBinding> textureIconBindings() {
        return pipelineTextureBindings(RESOURCE_LOCATION, true);
    }

    /**
     * The 1.21.6+ texture-icon bindings: the {@code RenderPipelines.GUI_TEXTURED} program field and
     * the {@code RenderPipeline}-first {@code blit}. Parameterised so the 1.21.11 profile can reuse
     * it with the {@code Identifier} resource-location rename and without the removed
     * {@code AbstractTexture.setFilter}.
     *
     * @param locationClass Mojmap resource-location class ({@code ResourceLocation}, or
     *                      {@code Identifier} from 1.21.11)
     * @param withSetFilter whether to bind {@code AbstractTexture.setFilter} (gone in 1.21.11)
     */
    protected final List<MemberBinding> pipelineTextureBindings(String locationClass, boolean withSetFilter) {
        List<MemberBinding> bindings = new ArrayList<>();
        bindings.add(method(MemberRef.MINECRAFT_TEXTURE_MANAGER, TEXTURE_ICONS, MINECRAFT,
                "getTextureManager()"));
        bindings.add(method(MemberRef.NATIVE_IMAGE_READ, TEXTURE_ICONS, NATIVE_IMAGE,
                "read(java.io.InputStream)"));
        bindings.add(clazz(MemberRef.DYNAMIC_TEXTURE_CLASS, TEXTURE_ICONS, DYNAMIC_TEXTURE));
        if (withSetFilter) {
            bindings.add(method(MemberRef.TEXTURE_SET_FILTER, TEXTURE_ICONS, ABSTRACT_TEXTURE,
                    "setFilter(boolean,boolean)"));
        }
        bindings.add(method(MemberRef.TEXTURE_MANAGER_REGISTER, TEXTURE_ICONS, TEXTURE_MANAGER,
                "register(" + locationClass + "," + ABSTRACT_TEXTURE + ")"));
        bindings.add(method(MemberRef.RESOURCE_LOCATION_OF, TEXTURE_ICONS, locationClass,
                "fromNamespaceAndPath(java.lang.String,java.lang.String)"));
        bindings.add(field(MemberRef.RENDER_PIPELINES_GUI_TEXTURED, TEXTURE_ICONS, RENDER_PIPELINES,
                "GUI_TEXTURED"));
        bindings.add(method(MemberRef.GUI_BLIT, TEXTURE_ICONS, guiGraphicsClass(),
                "blit(" + RENDER_PIPELINE + "," + locationClass
                        + ",int,int,float,float,int,int,int,int,int,int,int)"));
        return List.copyOf(bindings);
    }
}
