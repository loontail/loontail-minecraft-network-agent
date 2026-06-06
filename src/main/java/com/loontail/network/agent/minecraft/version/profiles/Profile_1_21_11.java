package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;

import java.util.List;

/**
 * Minecraft 1.21.11 (and newer 1.x releases). Inherits the full 1.21.9 surface — 2D pose,
 * RenderPipeline blit, event-record input, async skins and NameAndId operators — and adds the one
 * thing that drifted in 1.21.11: the {@code net.minecraft.resources.ResourceLocation} class was
 * renamed to {@code net.minecraft.resources.Identifier}, and {@code AbstractTexture.setFilter} was
 * removed (the GpuSampler era). Only the texture-icon bindings reference a resource location, so
 * that is the only fragment that changes; everything else resolves unchanged.
 *
 * <p>This profile is also the forward-compatible catch-all for releases at or above 1.21.11 (a
 * future {@code 1.21.x}/{@code 1.22} is picked up automatically); it explicitly excludes the
 * deobfuscated calendar era (26.x), which {@link Profile_26_1} owns.
 */
public class Profile_1_21_11 extends Profile_1_21_9 {

    protected static final String IDENTIFIER = "net.minecraft.resources.Identifier";

    @Override
    public String id() {
        return "1.21.11+";
    }

    @Override
    public boolean supports(McVersion version) {
        // 1.21.11+ releases (and forward), but never the deobfuscated calendar runtime (26.x),
        // which is claimed first by Profile_26_1 and excluded here as a belt-and-braces guard.
        return version.isAtLeast(21, 11) && !version.isDeobfuscatedRuntime();
    }

    @Override
    protected List<MemberBinding> textureIconBindings() {
        // ResourceLocation -> Identifier rename; AbstractTexture.setFilter removed (GpuSampler era).
        return pipelineTextureBindings(IDENTIFIER, false);
    }
}
