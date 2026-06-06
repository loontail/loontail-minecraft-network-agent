package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.Lang;
import com.loontail.network.core.api.Dtos;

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
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.accept"), true, true,
                    () -> actions.runAndReload(network.api().acceptJoinRequest(id))));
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
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.join"), true, true,
                    () -> actions.connectFromTicket(network.api().acceptInvite(id), null)));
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
}
