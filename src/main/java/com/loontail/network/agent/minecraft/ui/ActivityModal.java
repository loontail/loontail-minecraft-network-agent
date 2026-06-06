package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.CompatText;
import com.loontail.network.agent.Lang;
import com.loontail.network.agent.LocalIdentity;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.compat.Compatibility;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static com.loontail.network.agent.minecraft.ui.UiText.orEmpty;
import static com.loontail.network.agent.minecraft.ui.UiText.parseUuid;

/**
 * The Activity modal: the notifications inbox — incoming friend requests, join
 * requests, world invites and invite approvals — each with accept/decline (or
 * approve/revoke) actions.
 */
final class ActivityModal implements OverlayModal {

    @Override
    public String title() {
        return Lang.t("loontail.network.tab.activity");
    }

    @Override
    public void render(Widgets widgets, Rect body, ModalView view) throws Exception {
        Rect list = new Rect(body.x(), body.y() + Theme.GAP, body.width(),
                body.height() - Theme.GAP - 2);
        ModalShell.renderList(widgets, list, buildRows(view),
                Lang.t("loontail.network.inbox.empty.title"));
    }

    static List<RowList.Row> buildRows(ModalView view) {
        List<RowList.Row> rows = new ArrayList<>();
        NetworkData data = view.data();
        ModalActions actions = view.actions();
        AgentRuntime network = view.network();
        for (Dtos.FriendRequestDto request : orEmpty(data.friendRequests)) {
            String name = request.fromUser() != null ? request.fromUser().username() : "?";
            UUID id = request.id();
            RowList.Row row = RowList.Row.of(name, avatarOf(request.fromUser()))
                    .second(Lang.t("loontail.network.inbox.friend_sub"), Theme.TEXT_MUTED, false);
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.accept"), true, true,
                    () -> actions.runAndReload(network.api().acceptFriendRequest(id))));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> actions.runAndReload(network.api().declineFriendRequest(id))));
            rows.add(row);
        }
        for (Dtos.JoinRequestDto request : orEmpty(data.joinRequests)) {
            String name = request.requester() != null ? request.requester().username() : "?";
            UUID id = request.id();
            RowList.Row row = RowList.Row.of(name, avatarOf(request.requester()))
                    .second(Lang.t("loontail.network.inbox.join_sub"), Theme.TEXT_MUTED, false);
            // The requester would connect to my world, so they must match my version/loader. An
            // incompatible requester shows the reason and offers no Accept — only Decline.
            Compatibility.Verdict verdict = verdictForUser(view, request.requester());
            if (verdict.compatible()) {
                row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.accept"), true, true,
                        () -> actions.runAndReload(network.api().acceptJoinRequest(id))));
            } else {
                row.second(CompatText.shortLabel(verdict.reason()), Theme.TEXT_FAINT, false);
            }
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> actions.runAndReload(network.api().declineJoinRequest(id))));
            rows.add(row);
        }
        for (Dtos.WorldInviteDto invite : orEmpty(data.invites)) {
            String hostName = invite.host() != null ? invite.host().username() : "?";
            String name = invite.inviter() != null ? invite.inviter().username() : hostName;
            UUID id = invite.id();
            UUID avatar = invite.inviter() != null ? avatarOf(invite.inviter()) : avatarOf(invite.host());
            RowList.Row row = RowList.Row.of(name, avatar)
                    .second(Lang.t("loontail.network.inbox.invite_sub", hostName), Theme.TEXT_MUTED, false);
            // Accepting joins the host's world, so I must match the host's version/loader. When the
            // host isn't a direct friend (friend-of-friend), the authoritative gate at connect applies.
            // An incompatible host shows the reason and offers no Join — only Decline.
            Compatibility.Verdict verdict = verdictForUser(view, invite.host());
            if (verdict.compatible()) {
                row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.join"), true, true,
                        () -> actions.connectFromTicket(network.api().acceptInvite(id), null)));
            } else {
                row.second(CompatText.shortLabel(verdict.reason()), Theme.TEXT_FAINT, false);
            }
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> actions.runAndReload(network.api().declineInvite(id))));
            rows.add(row);
        }
        for (Dtos.WorldInviteDto invite : orEmpty(data.approvals)) {
            String invitee = invite.invitee() != null ? invite.invitee().username() : "?";
            String inviter = invite.inviter() != null ? invite.inviter().username() : "?";
            UUID id = invite.id();
            RowList.Row row = RowList.Row.of(invitee, avatarOf(invite.invitee()))
                    .second(Lang.t("loontail.network.inbox.approval_sub", inviter), Theme.TEXT_MUTED, false);
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.approve"), true, true,
                    () -> actions.runAndReload(network.api().approveInvite(id))));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> actions.runAndReload(network.api().revokeInvite(id))));
            rows.add(row);
        }
        return rows;
    }

    private static UUID avatarOf(Dtos.UserDto user) {
        return user != null ? parseUuid(user.minecraftUuid()) : null;
    }

    /**
     * Compatibility of the local player with {@code user} (the would-be host or guest), looked up
     * from the loaded friends list for their reported version/loader. Returns compatible when the
     * local identity is unresolved or {@code user} isn't a direct friend — the authoritative gate at
     * connect time still enforces it for those cases.
     */
    private static Compatibility.Verdict verdictForUser(ModalView view, Dtos.UserDto user) {
        LocalIdentity me = view.localIdentity();
        if (me == null || user == null) {
            return Compatibility.Verdict.OK;
        }
        Dtos.FriendPresenceDto friend = findFriend(view.data(), user.id());
        if (friend == null) {
            return Compatibility.Verdict.OK;
        }
        return Compatibility.check(me.minecraftVersion(), me.loader(),
                friend.minecraftVersion(), friend.loaderValue());
    }

    private static Dtos.FriendPresenceDto findFriend(NetworkData data, UUID id) {
        for (Dtos.FriendPresenceDto friend : orEmpty(data.friends)) {
            if (id.equals(friend.id())) {
                return friend;
            }
        }
        return null;
    }
}
