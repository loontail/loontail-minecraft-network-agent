package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;
import com.loontail.network.core.LoontailNetwork;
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
    public String title(NetworkOverlay host) {
        return Lang.t("loontail.network.tab.activity");
    }

    @Override
    public void render(NetworkOverlay host, Canvas canvas, Rect body) throws Exception {
        LoontailNetwork network = host.network();
        Rect list = new Rect(body.x(), body.y() + Theme.GAP, body.width(),
                body.height() - Theme.GAP - 2);
        List<RowList.Row> rows = buildRows(host, network);
        if (rows.isEmpty()) {
            canvas.textCentered(Lang.t("loontail.network.inbox.empty.title"), list.centerX(),
                    list.y() + list.height() / 2 - 4, Theme.TEXT_MUTED);
            return;
        }
        RowList.draw(host, canvas, list, rows);
    }

    private List<RowList.Row> buildRows(NetworkOverlay host, LoontailNetwork network) {
        List<RowList.Row> rows = new ArrayList<>();
        if (network == null) {
            return rows;
        }
        NetworkData data = host.data();
        for (Dtos.FriendRequestDto request : orEmpty(data.friendRequests)) {
            String name = request.fromUser() != null ? request.fromUser().username() : "?";
            UUID id = request.id();
            RowList.Row row = RowList.Row.of(name, avatarOf(request.fromUser()))
                    .second(Lang.t("loontail.network.inbox.friend_sub"), Theme.TEXT_MUTED, false);
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.accept"), true, true,
                    () -> host.runAndReload(network.api().acceptFriendRequest(id))));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> host.runAndReload(network.api().declineFriendRequest(id))));
            rows.add(row);
        }
        for (Dtos.JoinRequestDto request : orEmpty(data.joinRequests)) {
            String name = request.requester() != null ? request.requester().username() : "?";
            UUID id = request.id();
            RowList.Row row = RowList.Row.of(name, avatarOf(request.requester()))
                    .second(Lang.t("loontail.network.inbox.join_sub"), Theme.TEXT_MUTED, false);
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.accept"), true, true,
                    () -> host.runAndReload(network.api().acceptJoinRequest(id))));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> host.runAndReload(network.api().declineJoinRequest(id))));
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
                    () -> acceptInvite(host, network, id)));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> host.runAndReload(network.api().declineInvite(id))));
            rows.add(row);
        }
        for (Dtos.WorldInviteDto invite : orEmpty(data.approvals)) {
            String invitee = invite.invitee() != null ? invite.invitee().username() : "?";
            String inviter = invite.inviter() != null ? invite.inviter().username() : "?";
            UUID id = invite.id();
            RowList.Row row = RowList.Row.of(invitee, avatarOf(invite.invitee()))
                    .second(Lang.t("loontail.network.inbox.approval_sub", inviter), Theme.TEXT_MUTED, false);
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.approve"), true, true,
                    () -> host.runAndReload(network.api().approveInvite(id))));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.decline"), false, true,
                    () -> host.runAndReload(network.api().revokeInvite(id))));
            rows.add(row);
        }
        return rows;
    }

    private void acceptInvite(NetworkOverlay host, LoontailNetwork network, UUID inviteId) {
        network.api().acceptInvite(inviteId).whenComplete((ticket, error) -> {
            if (error == null && ticket != null) {
                host.connect(ticket, null);
            } else {
                host.toastError(error);
            }
        });
    }

    private static UUID avatarOf(Dtos.UserDto user) {
        return user != null ? parseUuid(user.minecraftUuid()) : null;
    }
}
