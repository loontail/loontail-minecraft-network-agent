package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.CompatText;
import com.loontail.network.agent.Lang;
import com.loontail.network.agent.LocalIdentity;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.compat.Compatibility;
import com.loontail.network.core.model.NetworkStatus;

import java.util.ArrayList;
import java.util.List;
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
    public String title() {
        return Lang.t("loontail.network.tab.friends");
    }

    @Override
    public void render(Widgets widgets, Rect body, ModalView view) throws Exception {
        Surface canvas = widgets.canvas();
        NetworkData data = view.data();
        int pad = Theme.PAD;
        int x = body.x() + pad;
        int innerRight = body.right() - pad;

        // Identity header.
        int identityY = body.y() + Theme.GAP;
        canvas.selfAvatar(x, identityY, Theme.AVATAR);
        int identityTextX = x + Theme.AVATAR + 6;
        canvas.textClipped(view.selfName(), identityTextX, identityY, innerRight - identityTextX, Theme.TEXT);
        boolean ready = view.authenticated();
        String connection = ready ? Lang.t("loontail.network.conn.online")
                : Lang.t(data.offline ? "loontail.network.conn.offline"
                : "loontail.network.conn.connecting");
        canvas.text(connection, identityTextX, identityY + 10, ready ? Theme.ONLINE : Theme.TEXT_MUTED);

        // Search field.
        int searchY = identityY + Theme.AVATAR + Theme.GAP;
        widgets.searchField(new Rect(x, searchY, innerRight - x, Theme.FIELD_H), data.query,
                view.searchFocused(), view.actions()::focusSearch);

        // List.
        int listTop = searchY + Theme.FIELD_H + Theme.GAP;
        Rect list = new Rect(body.x(), listTop, body.width(), body.bottom() - listTop - 2);
        ModalShell.renderList(widgets, list, buildRows(view), emptyMessage(view));
    }

    static List<RowList.Row> buildRows(ModalView view) {
        List<RowList.Row> rows = new ArrayList<>();
        NetworkData data = view.data();
        if (trimmedQuery(data.query).length() >= 2 && data.searchResults != null) {
            for (Dtos.SearchResultDto result : data.searchResults) {
                rows.add(searchRow(view, result));
            }
            return rows;
        }
        for (Dtos.FriendPresenceDto friend : orEmpty(data.friends)) {
            rows.add(friendRow(view, friend));
        }
        return rows;
    }

    private static RowList.Row friendRow(ModalView view, Dtos.FriendPresenceDto friend) {
        NetworkData data = view.data();
        NetworkStatus status = friend.networkStatus();
        UUID worldId = friend.currentWorldSessionId();
        UUID friendId = friend.id();
        UUID joined = view.joinedWorldSessionId();
        boolean inTheirWorld = joined != null && worldId != null && joined.equals(worldId);
        boolean inMyWorld = view.hosting() && view.worldPlayerNames().contains(friend.username());

        RowList.Row row = RowList.Row.of(friend.username(), parseUuid(friend.minecraftUuid()));
        if (inMyWorld) {
            row.second(Lang.t("loontail.network.status.in_your_world"), Theme.ONLINE, true);
        } else if (inTheirWorld) {
            row.second(Lang.t("loontail.network.status.connected"), Theme.ONLINE, true);
        } else {
            UUID inviteWorld = view.inviteWorld();
            boolean wouldJoin = worldId != null
                    && (status == NetworkStatus.JOINABLE || status == NetworkStatus.IN_WORLD);
            boolean wouldInvite = status == NetworkStatus.ONLINE && inviteWorld != null;
            Compatibility.Verdict verdict = (wouldJoin || wouldInvite)
                    ? compatibility(view, friend) : Compatibility.Verdict.OK;
            // The status line spells out what the friend is on — "Fabric 1.21.5", "Vanilla 1.21.4",
            // "Unknown loader …" — falling back to the plain status when they reported no setup. A
            // mismatch dims the line and blocks the Join/Ask/Invite action.
            String setup = CompatText.setupLabel(friend.minecraftVersion(), friend.loaderValue());
            // When we show the friend's version/loader, the dot just means "online" (green) — or grey
            // when offline; the in-world/joinable hue is reserved for the literal status word, used
            // only as the fallback when the friend reported no setup. Incompatibility is conveyed
            // solely by the absence of a join/invite action, never by the colour.
            if (setup != null) {
                row.second(setup, status == NetworkStatus.OFFLINE ? Theme.OFFLINE : Theme.ONLINE, true);
            } else {
                row.second(Lang.t(status.translationKey()), Theme.statusColor(status), true);
            }
            // An incompatible friend carries no join/invite action (only the remove ✕ below);
            // compatible friends keep Join/Ask/Invite.
            if (verdict.compatible()) {
                if (status == NetworkStatus.JOINABLE && worldId != null) {
                    row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.join"), true, true,
                            () -> directJoin(view, worldId, friend.username())));
                } else if (status == NetworkStatus.IN_WORLD && worldId != null) {
                    row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.ask"), false,
                            !data.pendingJoinWorlds.contains(worldId), () -> askJoin(view, worldId)));
                } else if (status == NetworkStatus.ONLINE && inviteWorld != null) {
                    row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.invite"), false,
                            !isInvited(data, friendId), () -> sendInvite(view, inviteWorld, friendId)));
                }
            }
        }
        row.actions.add(new RowList.Action("✕", false, true, true,
                () -> view.actions().runAndReload(view.network().api().removeFriend(friendId))));
        return row;
    }

    private static RowList.Row searchRow(ModalView view, Dtos.SearchResultDto result) {
        if (result.isFriend()) {
            Dtos.FriendPresenceDto friend = findFriend(view.data(), result.id());
            if (friend != null) {
                return friendRow(view, friend);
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
                    () -> addFriend(view, userId)));
        }
        return row;
    }

    private static String emptyMessage(ModalView view) {
        NetworkData data = view.data();
        if (!view.authenticated()) {
            return Lang.t(data.offline ? "loontail.network.state.error.title"
                    : "loontail.network.state.offline.title");
        }
        if (trimmedQuery(data.query).length() >= 2 && data.searchResults != null) {
            return Lang.t("loontail.network.find.empty");
        }
        if (data.friends == null) {
            return Lang.t("loontail.network.state.loading");
        }
        return Lang.t("loontail.network.friends.empty.title");
    }

    // --- Actions -----------------------------------------------------------

    private static void directJoin(ModalView view, UUID worldId, String name) {
        AgentRuntime network = view.network();
        view.actions().connectFromTicket(network.join().createDirectTicket(worldId), name);
    }

    private static void askJoin(ModalView view, UUID worldId) {
        AgentRuntime network = view.network();
        view.data().pendingJoinWorlds.add(worldId);
        network.join().requestJoin(worldId).whenComplete((result, error) -> {
            if (error == null) {
                view.actions().info(Lang.t("loontail.network.toast.request_sent"),
                        Lang.t("loontail.network.toast.request_sent.body"));
            } else {
                view.actions().toastError(error);
            }
        });
    }

    private static void sendInvite(ModalView view, UUID worldId, UUID friendId) {
        // The disabled button is only an affordance; the send must fail safe too, so a stale/raced
        // click can't dispatch an invite to a friend we know is incompatible (no server backstop here).
        Dtos.FriendPresenceDto friend = findFriend(view.data(), friendId);
        if (friend != null) {
            Compatibility.Verdict verdict = compatibility(view, friend);
            if (!verdict.compatible()) {
                view.actions().info(Lang.t("loontail.network.toast.incompatible"),
                        CompatText.toastBody(verdict.reason(), friend.minecraftVersion(),
                                friend.loaderValue()));
                return;
            }
        }
        AgentRuntime network = view.network();
        view.data().pendingInviteIds.add(friendId);
        network.api().createInvite(worldId, friendId).whenComplete((result, error) -> {
            if (error == null) {
                view.actions().info(Lang.t("loontail.network.toast.invite_sent"),
                        Lang.t("loontail.network.toast.invite_sent.body"));
            } else {
                view.data().pendingInviteIds.remove(friendId);
                view.actions().toastError(error);
            }
            view.actions().reload();
        });
    }

    private static void addFriend(ModalView view, UUID userId) {
        AgentRuntime network = view.network();
        view.data().markOutgoingRequest(userId, true);
        network.api().sendFriendRequest(userId).whenComplete((result, error) -> {
            if (error != null) {
                view.data().markOutgoingRequest(userId, false);
                view.actions().toastError(error);
            }
            view.actions().reload();
        });
    }

    // --- Queries -----------------------------------------------------------

    /**
     * Whether the local player can join/invite this friend. Returns compatible when the local
     * identity isn't resolved yet (pre-bootstrap) so the UI never blocks on missing self-data;
     * the authoritative gate at connect time still enforces it.
     */
    private static Compatibility.Verdict compatibility(ModalView view, Dtos.FriendPresenceDto friend) {
        LocalIdentity me = view.localIdentity();
        if (me == null) {
            return Compatibility.Verdict.OK;
        }
        return Compatibility.check(me.minecraftVersion(), me.loader(),
                friend.minecraftVersion(), friend.loaderValue());
    }

    private static boolean isInvited(NetworkData data, UUID friendId) {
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

    private static Dtos.FriendPresenceDto findFriend(NetworkData data, UUID userId) {
        for (Dtos.FriendPresenceDto friend : orEmpty(data.friends)) {
            if (friend.id().equals(userId)) {
                return friend;
            }
        }
        return null;
    }
}
