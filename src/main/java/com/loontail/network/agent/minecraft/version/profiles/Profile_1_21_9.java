package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.HookKind;
import com.loontail.network.agent.minecraft.version.HookSpec;
import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.MemberBinding;
import com.loontail.network.agent.minecraft.version.MemberRef;

import java.util.List;

import static com.loontail.network.agent.minecraft.version.FeatureGroup.AVATARS;
import static com.loontail.network.agent.minecraft.version.FeatureGroup.INPUT;
import static com.loontail.network.agent.minecraft.version.MemberBinding.constructor;
import static com.loontail.network.agent.minecraft.version.MemberBinding.field;
import static com.loontail.network.agent.minecraft.version.MemberBinding.method;

/**
 * Minecraft 1.21.9–1.21.10. On top of the 1.21.6 drawing drift (2D pose + RenderPipeline blit,
 * inherited from {@link Profile_1_21_6}), 1.21.9 brought three more changes:
 *
 * <ul>
 *   <li><b>Event-record input.</b> The GUI input model became single event records:
 *       {@code keyPressed(KeyEvent)}, {@code mouseClicked(MouseButtonEvent,boolean)} and
 *       {@code charTyped(CharacterEvent)} (scroll kept its primitive signature), and {@code Screen}
 *       stopped declaring the mouse/char methods (they live on the {@code ContainerEventHandler}
 *       chain). {@link #inputBindings()} reads the values back off the records and
 *       {@link #inputHooks()} targets the new owners/signatures.</li>
 *   <li><b>Async skins.</b> {@code SkinManager.getInsecureSkin} was removed; skins load
 *       asynchronously via {@code createLookup(GameProfile,boolean)} → {@code Supplier<PlayerSkin>},
 *       and {@code PlayerSkin} moved to {@code net.minecraft.world.entity.player.PlayerSkin}.</li>
 *   <li><b>NameAndId operators.</b> {@code PlayerList.op/deop/isOp} take
 *       {@code net.minecraft.server.players.NameAndId} instead of {@code GameProfile}, sourced from
 *       the new {@code Player.nameAndId()}.</li>
 * </ul>
 */
public class Profile_1_21_9 extends Profile_1_21_6 {

    protected static final String KEY_EVENT = "net.minecraft.client.input.KeyEvent";
    protected static final String MOUSE_EVENT = "net.minecraft.client.input.MouseButtonEvent";
    protected static final String CHAR_EVENT = "net.minecraft.client.input.CharacterEvent";
    protected static final String NAME_AND_ID = "net.minecraft.server.players.NameAndId";
    protected static final String PLAYER_SKIN_MODERN = "net.minecraft.world.entity.player.PlayerSkin";

    @Override
    public String id() {
        return "1.21.9-1.21.10";
    }

    @Override
    public boolean supports(McVersion version) {
        // Release window 1.21.9–1.21.10 only. The upper bound also excludes calendar/26.x
        // (isAtLeast returns true for those) so the deobfuscated era never lands here.
        return version.isAtLeast(21, 9) && !version.isAtLeast(21, 11);
    }

    @Override
    protected List<MemberBinding> inputBindings() {
        return List.of(
                method(MemberRef.KEY_EVENT_KEY, INPUT, KEY_EVENT, "key()"),
                field(MemberRef.MOUSE_EVENT_X, INPUT, MOUSE_EVENT, "x"),
                field(MemberRef.MOUSE_EVENT_Y, INPUT, MOUSE_EVENT, "y"),
                method(MemberRef.MOUSE_EVENT_BUTTON, INPUT, MOUSE_EVENT, "button()"),
                field(MemberRef.CHAR_EVENT_CODEPOINT, INPUT, CHAR_EVENT, "codepoint"));
    }

    @Override
    protected List<MemberBinding> avatarBindings() {
        // getInsecureSkin removed → async createLookup(GameProfile,boolean) -> Supplier<PlayerSkin>;
        // PlayerSkin moved to net.minecraft.world.entity.player.PlayerSkin (the FACE_DRAW param too).
        return List.of(
                method(MemberRef.MINECRAFT_SKIN_MANAGER, AVATARS, MINECRAFT, "getSkinManager()"),
                method(MemberRef.MINECRAFT_GAME_PROFILE, AVATARS, MINECRAFT, "getGameProfile()"),
                method(MemberRef.SKIN_CREATE_LOOKUP, AVATARS, SKIN_MANAGER,
                        "createLookup(" + GAME_PROFILE + ",boolean)"),
                method(MemberRef.FACE_DRAW, AVATARS, faceRendererClass(),
                        faceDrawMethodName() + "(" + guiGraphicsClass() + "," + PLAYER_SKIN_MODERN + ",int,int,int)"),
                constructor(MemberRef.GAME_PROFILE_CTOR, AVATARS, GAME_PROFILE,
                        "<init>(java.util.UUID,java.lang.String)"));
    }

    @Override
    protected List<MemberBinding> integratedServerBindings() {
        return serverBindings(NAME_AND_ID, true);
    }

    @Override
    protected List<HookSpec> inputHooks() {
        String keyPressed = "keyPressed(" + KEY_EVENT + ")";
        String mouseClicked = "mouseClicked(" + MOUSE_EVENT + ",boolean)";
        String mouseScrolled = "mouseScrolled(double,double,double,double)";
        String charTyped = "charTyped(" + CHAR_EVENT + ")";
        // 1.21.9 input rewrite — single event records. Resolve each NAME on the root GuiEventListener
        // interface (see Profile_1_20_2#inputHooks): the intermediary records the override there, so an
        // own-class lookup on Screen/ContainerEventHandler misses and the overlay never receives input
        // (dead buttons, modals never open). Instrument every class that may override; the transformer
        // skips the ones whose bytecode doesn't declare the method on this version.
        return List.of(
                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, keyPressed, HookKind.KEY_PRESS),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, keyPressed, HookKind.KEY_PRESS),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, mouseClicked, HookKind.MOUSE_CLICK),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseClicked,
                        HookKind.MOUSE_CLICK),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseClicked,
                        HookKind.MOUSE_CLICK),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, mouseScrolled, HookKind.MOUSE_SCROLL),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseScrolled,
                        HookKind.MOUSE_SCROLL),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, mouseScrolled,
                        HookKind.MOUSE_SCROLL),

                HookSpec.inherited(SCREEN, GUI_EVENT_LISTENER, charTyped, HookKind.CHAR_TYPED),
                HookSpec.inherited(ABSTRACT_CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, charTyped,
                        HookKind.CHAR_TYPED),
                HookSpec.inherited(CONTAINER_EVENT_HANDLER, GUI_EVENT_LISTENER, charTyped,
                        HookKind.CHAR_TYPED));
    }
}
