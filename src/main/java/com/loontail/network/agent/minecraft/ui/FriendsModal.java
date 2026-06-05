package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.Lang;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.model.NetworkStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.loontail.network.agent.minecraft.ui.UiText.orEmpty;
import static com.loontail.network.agent.minecraft.ui.UiText.parseUuid;
import static com.loontail.network.agent.minecraft.ui.UiText.trimmedQuery;

/**
 * The Friends / profile modal: the player's identity, a live player search, and the
 * friends list with per-friend status and Join / Ask / Invite / Remove actions. When
 * a query is entered the list shows search results (Add / Added) instead.
 */
final class FriendsModal implements OverlayModal {

    @Override
    public String title(NetworkOverlay host) {
        return Lang.t("loontail.network.tab.friends");
    }

    @Override
    public void render(NetworkOverlay host, Surface canvas, Rect body) throws Exception {
        AgentRuntime network = host.network();
        int pad = Theme.PAD;
        int x = body.x() + pad;
        int innerRight = body.right() - pad;

        // Identity header.
        int identityY = body.y() + Theme.GAP;
        canvas.selfAvatar(x, identityY, Theme.AVATAR);
        int identityTextX = x + Theme.AVATAR + 6;
        canvas.textClipped(host.selfName(), identityTextX, identityY, innerRight - identityTextX, Theme.TEXT);
        boolean ready = network != null && network.session().isAuthenticated();
        String connection = ready ? Lang.t("loontail.network.conn.online")
                : Lang.t(host.data().offline ? "loontail.network.conn.offline"
                : "loontail.network.conn.connecting");
        canvas.text(connection, identityTextX, identityY + 10, ready ? Theme.ONLINE : Theme.TEXT_MUTED);

        // Search field.
        int searchY = identityY + Theme.AVATAR + Theme.GAP;
        host.searchField(canvas, new Rect(x, searchY, innerRight - x, Theme.FIELD_H));

        // List.
        int listTop = searchY + Theme.FIELD_H + Theme.GAP;
        Rect list = new Rect(body.x(), listTop, body.width(), body.bottom() - listTop - 2);
        List<RowList.Row> rows = buildRows(host, network);
        if (rows.isEmpty()) {
            canvas.textCentered(emptyMessage(host, ready), list.centerX(),
                    list.y() + list.height() / 2 - 4, Theme.TEXT_MUTED);
            return;
        }
        RowList.draw(host, canvas, list, rows);
    }

    private List<RowList.Row> buildRows(NetworkOverlay host, AgentRuntime network) {
        List<RowList.Row> rows = new ArrayList<>();
        if (network == null) {
            return rows;
        }
        NetworkData data = host.data();
        // Compute the per-render-pass facts ONCE; passing them down keeps the per-result
        // search rows from re-walking the integrated server (audit mc-ui-overlay#51).
        UUID inviteWorld = inviteWorld(host, network);
        Set<String> members = host.worldPlayerNames();
        if (trimmedQuery(data.query).length() >= 2 && data.searchResults != null) {
            for (Dtos.SearchResultDto result : data.searchResults) {
                rows.add(searchRow(host, network, result, inviteWorld, members));
            }
            return rows;
        }
        for (Dtos.FriendPresenceDto friend : orEmpty(data.friends)) {
            rows.add(friendRow(host, network, friend, inviteWorld, members));
        }
        return rows;
    }

    private RowList.Row friendRow(NetworkOverlay host, AgentRuntime network,
                                  Dtos.FriendPresenceDto friend, UUID inviteWorld, Set<String> members) {
        NetworkData data = host.data();
        NetworkStatus status = friend.networkStatus();
        UUID worldId = friend.currentWorldSessionId();
        UUID friendId = friend.id();
        UUID joined = host.joinedWorldSessionId();
        boolean inTheirWorld = joined != null && worldId != null && joined.equals(worldId);
        boolean inMyWorld = host.hostingNow() && members.contains(friend.username());

        RowList.Row row = RowList.Row.of(friend.username(), parseUuid(friend.minecraftUuid()));
        if (inMyWorld) {
            row.second(Lang.t("loontail.network.status.in_your_world"), Theme.ONLINE, true);
        } else if (inTheirWorld) {
            row.second(Lang.t("loontail.network.status.connected"), Theme.ONLINE, true);
        } else {
            row.second(Lang.t(status.translationKey()), Theme.statusColor(status), true);
            if (status == NetworkStatus.JOINABLE && worldId != null) {
                row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.join"), true, true,
                        () -> directJoin(host, network, worldId, friend.username())));
            } else if (status == NetworkStatus.IN_WORLD && worldId != null) {
                row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.ask"), false,
                        !data.pendingJoinWorlds.contains(worldId), () -> askJoin(host, network, worldId)));
            } else if (status == NetworkStatus.ONLINE && inviteWorld != null) {
                row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.invite"), false,
                        !isInvited(host, friendId), () -> sendInvite(host, network, inviteWorld, friendId)));
            }
        }
        row.actions.add(new RowList.Action("✕", false, true, true,
                () -> host.runAndReload(network.api().removeFriend(friendId))));
        return row;
    }

    private RowList.Row searchRow(NetworkOverlay host, AgentRuntime network,
                                  Dtos.SearchResultDto result, UUID inviteWorld, Set<String> members) {
        if (result.isFriend()) {
            Dtos.FriendPresenceDto friend = findFriend(host, result.id());
            if (friend != null) {
                return friendRow(host, network, friend, inviteWorld, members);
            }
        }
        RowList.Row row = RowList.Row.of(result.username(), parseUuid(result.minecraftUuid()));
        if (result.isFriend()) {
            row.actions.add(RowList.Action.disabled(Lang.t("loontail.network.action.friend")));
        } else if (result.hasOutgoingRequest()) {
            row.actions.add(RowList.Action.disabled(Lang.t("loontail.network.action.added")));
        } else {
            UUID userId = result.id();
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.add"), true, true,
                    () -> addFriend(host, network, userId)));
        }
        return row;
    }

    private String emptyMessage(NetworkOverlay host, boolean ready) {
        if (!ready) {
            return Lang.t(host.data().offline ? "loontail.network.state.error.title"
                    : "loontail.network.state.offline.title");
        }
        NetworkData data = host.data();
        if (trimmedQuery(data.query).length() >= 2 && data.searchResults != null) {
            return Lang.t("loontail.network.find.empty");
        }
        if (data.friends == null) {
            return Lang.t("loontail.network.state.loading");
        }
        return Lang.t("loontail.network.friends.empty.title");
    }

    // --- Actions -----------------------------------------------------------

    private void directJoin(NetworkOverlay host, AgentRuntime network, UUID worldId, String name) {
        network.join().createDirectTicket(worldId).whenComplete((ticket, error) -> {
            if (error == null && ticket != null) {
                host.connect(ticket, name);
            } else {
                host.toastError(error);
            }
        });
    }

    private void askJoin(NetworkOverlay host, AgentRuntime network, UUID worldId) {
        host.data().pendingJoinWorlds.add(worldId);
        network.join().requestJoin(worldId).whenComplete((result, error) -> {
            if (error == null) {
                host.info(Lang.t("loontail.network.toast.request_sent"),
                        Lang.t("loontail.network.toast.request_sent.body"));
            } else {
                host.toastError(error);
            }
        });
    }

    private void sendInvite(NetworkOverlay host, AgentRuntime network, UUID worldId, UUID friendId) {
        host.data().pendingInviteIds.add(friendId);
        network.api().createInvite(worldId, friendId).whenComplete((result, error) -> {
            if (error == null) {
                host.info(Lang.t("loontail.network.toast.invite_sent"),
                        Lang.t("loontail.network.toast.invite_sent.body"));
            } else {
                host.data().pendingInviteIds.remove(friendId);
                host.toastError(error);
            }
            host.reload();
        });
    }

    private void addFriend(NetworkOverlay host, AgentRuntime network, UUID userId) {
        host.data().markOutgoingRequest(userId, true);
        network.api().sendFriendRequest(userId).whenComplete((result, error) -> {
            if (error != null) {
                host.data().markOutgoingRequest(userId, false);
                host.toastError(error);
            }
            host.reload();
        });
    }

    // --- Queries -----------------------------------------------------------

    private UUID inviteWorld(NetworkOverlay host, AgentRuntime network) {
        if (network.presence().isHostingWorld()) {
            return network.presence().currentWorldSessionId();
        }
        if (host.joinedWorldAllowsFriendInvites()) {
            return host.joinedWorldSessionId();
        }
        return null;
    }

    private boolean isInvited(NetworkOverlay host, UUID friendId) {
        NetworkData data = host.data();
        if (data.pendingInviteIds.contains(friendId)) {
            return true;
        }
        for (Dtos.WorldInviteDto invite : orEmpty(data.outgoingInvites)) {
            if (invite.invitee() != null && friendId.equals(invite.invitee().id())) {
                return true;
            }
        }
        return false;
    }

    private Dtos.FriendPresenceDto findFriend(NetworkOverlay host, UUID userId) {
        for (Dtos.FriendPresenceDto friend : orEmpty(host.data().friends)) {
            if (friend.id().equals(userId)) {
                return friend;
            }
        }
        return null;
    }
}
