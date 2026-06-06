package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.Lang;

import java.util.ArrayList;
import java.util.List;

import static com.loontail.network.agent.minecraft.ui.UiText.parseUuid;

/**
 * The World settings modal (shown while hosting a local world): the world's join
 * settings (free join, friend-of-friend invites, cheats) and the list of friends
 * currently in the hosted world.
 */
final class WorldModal implements OverlayModal {

    @Override
    public String title() {
        return Lang.t("loontail.network.manage.title");
    }

    @Override
    public void render(Widgets widgets, Rect body, ModalView view) throws Exception {
        Surface canvas = widgets.canvas();
        if (!view.hosting()) {
            RowList.empty(widgets, body, Lang.t("loontail.network.manage.no_players.title"));
            return;
        }
        int pad = Theme.PAD;
        int rowH = 20;
        int y = body.y() + Theme.GAP;

        ModalActions actions = view.actions();
        widgets.toggleSwitch(new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.free_join"), view.joinable(),
                () -> view.network().presence().setJoinable(!view.network().presence().isJoinable()));
        y += rowH + Theme.GAP;

        widgets.toggleSwitch(new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.fof"), view.friendOfFriend(),
                () -> toggleFriendOfFriend(view));
        y += rowH + Theme.GAP;

        widgets.toggleSwitch(new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.commands"), view.cheatsAllowed(),
                () -> actions.world().setCheatsAllowed(!actions.world().cheatsAllowed()));
        y += rowH + Theme.GAP;

        canvas.hline(body.x() + pad, y, body.width() - pad * 2, Theme.DIVIDER);
        Rect list = new Rect(body.x(), y + Theme.GAP, body.width(), body.bottom() - y - Theme.GAP - 2);
        ModalShell.renderList(widgets, list, members(view),
                Lang.t("loontail.network.manage.no_players.title"));
    }

    /**
     * The guests connected to the local world (read from the integrated server snapshot;
     * excludes the host). Each guest can be op-ed / de-op-ed and kicked; an OP badge marks
     * current operators.
     */
    static List<RowList.Row> members(ModalView view) {
        List<RowList.Row> rows = new ArrayList<>();
        String self = view.selfName();
        ModalActions actions = view.actions();
        for (String[] player : view.worldPlayers()) {
            String name = player[0];
            String uuid = player[1];
            if (name.equals(self)) {
                continue; // the host is not a "guest" in their own world
            }
            boolean op = player.length > 2 && "1".equals(player[2]);
            RowList.Row row = RowList.Row.of(name, parseUuid(uuid))
                    .second(Lang.t("loontail.network.status.in_your_world"), Theme.ONLINE, true);
            if (op) {
                row.badge(Lang.t("loontail.network.manage.operator"));
            }
            row.actions.add(RowList.Action.text(
                    Lang.t(op ? "loontail.network.action.deop" : "loontail.network.action.op"),
                    false, true, () -> actions.world().setPlayerOp(uuid, !op)));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.kick"),
                    false, true, () -> actions.world().kickPlayer(uuid)));
            rows.add(row);
        }
        return rows;
    }

    private static void toggleFriendOfFriend(ModalView view) {
        AgentRuntime network = view.network();
        String next = view.friendOfFriend() ? "host_only" : "friends_of_friends";
        network.presence().updateWorldSettings(null, next).whenComplete((world, error) -> {
            if (error != null) {
                view.actions().toastError(error);
            }
        });
    }
}
