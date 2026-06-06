package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.McVersion;

/**
 * Minecraft 26.1 and newer — the calendar-versioned, <em>deobfuscated</em> era. From
 * {@code 26.1-snapshot-1} Mojang stopped obfuscating the client and stopped shipping
 * {@code client_mappings}, so the runtime already carries Mojmap names and {@link Mappings}
 * resolves every binding to itself (identity). This profile therefore inherits the entire
 * {@link Profile_1_21_11} surface (2D pose, RenderPipeline blit, event-record input, async
 * skins, NameAndId operators, the {@code Identifier} resource location) and claims the calendar era.
 *
 * <p>26.1 moved the client GUI to the render-state extraction model, which renamed the drawing
 * surface and a few methods (signatures otherwise identical to 1.21.11). These were checked against
 * the real {@code 26.1 client.jar} by {@code Nextgen26JarVerify} (which reads the deobfuscated class
 * metadata directly — there is no {@code client.txt}) and are the only drift from 1.21.11:
 * <ul>
 *   <li>{@code GuiGraphics} → {@code net.minecraft.client.gui.GuiGraphicsExtractor};</li>
 *   <li>{@code GuiGraphics.drawString(...)} → {@code GuiGraphicsExtractor.text(...)};</li>
 *   <li>{@code Screen.render(...)} → {@code Screen.extractRenderState(GuiGraphicsExtractor,int,int,float)}
 *       (TitleScreen overrides it, same param layout, so the ASM render hook is unchanged);</li>
 *   <li>{@code PlayerFaceRenderer.draw(...)} →
 *       {@code PlayerFaceExtractor.extractRenderState(GuiGraphicsExtractor,PlayerSkin,int,int,int)}.</li>
 * </ul>
 * Input, world hosting (NameAndId), direct connect, sound, toasts, the {@code Identifier} resource
 * location, the RenderPipeline blit and the async skin all carry over from 1.21.11 unchanged
 * (jar-verified). One residual risk the jar cannot settle: whether drawing into the
 * {@code GuiGraphicsExtractor} during {@code extractRenderState} visibly renders (it should — that is
 * the screen's own draw surface) — confirm with a live 26.x launch. See {@code docs/versioning-and-mappings.md}.
 */
public final class Profile_26_1 extends Profile_1_21_11 {

    @Override
    public String id() {
        return "26.1+";
    }

    @Override
    public boolean supports(McVersion version) {
        return version.isDeobfuscatedRuntime();
    }

    @Override
    protected String guiGraphicsClass() {
        return "net.minecraft.client.gui.GuiGraphicsExtractor";
    }

    @Override
    protected String drawStringMethodName() {
        return "text";
    }

    @Override
    protected String renderMethodName() {
        return "extractRenderState";
    }

    @Override
    protected String faceRendererClass() {
        return "net.minecraft.client.gui.components.PlayerFaceExtractor";
    }

    @Override
    protected String faceDrawMethodName() {
        return "extractRenderState";
    }
}
