package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;
import com.loontail.network.core.LoontailNetwork;
import com.loontail.network.core.api.Dtos;

import java.util.ArrayList;
import java.util.List;

import static com.loontail.network.agent.minecraft.ui.UiText.parseUuid;

/**
 * The World settings modal (shown while hosting a local world): the world's join
 * settings (free join, friend-of-friend invites), a stop-hosting action, and the
 * list of friends currently in the hosted world.
 */
final class WorldModal implements OverlayModal {

    @Override
    public String title(NetworkOverlay host) {
        return Lang.t("loontail.network.manage.title");
    }

    @Override
    public void render(NetworkOverlay host, Canvas canvas, Rect body) throws Exception {
        LoontailNetwork network = host.network();
        if (network == null || !network.presence().isHostingWorld()) {
            canvas.textCentered(Lang.t("loontail.network.manage.no_players.title"), body.centerX(),
                    body.y() + body.height() / 2 - 4, Theme.TEXT_MUTED);
            return;
        }
        int pad = Theme.PAD;
        int rowH = 20;
        int y = body.y() + Theme.GAP;

        boolean joinable = network.presence().isJoinable();
        host.toggleSwitch(canvas, new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.free_join"), joinable,
                () -> network.presence().setJoinable(!network.presence().isJoinable()));
        y += rowH + Theme.GAP;

        host.toggleSwitch(canvas, new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.fof"), friendOfFriendOn(network),
                () -> toggleFriendOfFriend(host, network));
        y += rowH + Theme.GAP;

        host.toggleSwitch(canvas, new Rect(body.x(), y, body.width(), rowH),
                Lang.t("loontail.network.settings.commands"), host.world().cheatsAllowed(),
                () -> host.world().setCheatsAllowed(!host.world().cheatsAllowed()));
        y += rowH + Theme.GAP;

        canvas.hline(body.x() + pad, y, body.width() - pad * 2, Theme.DIVIDER);
        Rect list = new Rect(body.x(), y + Theme.GAP, body.width(), body.bottom() - y - Theme.GAP - 2);
        List<RowList.Row> members = members(host);
        if (members.isEmpty()) {
            canvas.textCentered(Lang.t("loontail.network.manage.no_players.title"), list.centerX(),
                    list.y() + list.height() / 2 - 4, Theme.TEXT_MUTED);
            return;
        }
        RowList.draw(host, canvas, list, members);
    }

    /**
     * The guests connected to the local world (read from the integrated server;
     * excludes the host). Each guest can be op-ed / de-op-ed and kicked; an OP badge
     * marks current operators.
     */
    private List<RowList.Row> members(NetworkOverlay host) {
        List<RowList.Row> rows = new ArrayList<>();
        String self = host.selfName();
        for (String[] player : host.world().worldPlayers()) {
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
                    false, true, () -> host.world().setPlayerOp(uuid, !op)));
            row.actions.add(RowList.Action.text(Lang.t("loontail.network.action.kick"),
                    false, true, () -> host.world().kickPlayer(uuid)));
            rows.add(row);
        }
        return rows;
    }

    private void toggleFriendOfFriend(NetworkOverlay host, LoontailNetwork network) {
        String next = friendOfFriendOn(network) ? "host_only" : "friends_of_friends";
        network.presence().updateWorldSettings(null, next).whenComplete((world, error) -> {
            if (error != null) {
                host.toastError(error);
            }
        });
    }

    private boolean friendOfFriendOn(LoontailNetwork network) {
        Dtos.WorldSessionDto world = network.presence().currentWorld();
        return world != null && "friends_of_friends".equals(world.invitePolicyOrDefault());
    }
}
