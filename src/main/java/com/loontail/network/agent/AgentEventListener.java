package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.signaling.ServerEventListener;

import java.util.UUID;

/**
 * Reacts to signaling events: shows toasts, opens the host relay tunnel when a
 * guest arrives, and surfaces the join address when
 * a join request is accepted. The agent-native equivalent of the mod's
 * {@code ClientEventListener}; all UI work is delegated to the {@link NetworkUi}.
 * {@link NetworkUi#refresh()} runs synchronously on the calling (signaling) thread;
 * thread-safety comes from {@code NetworkData}'s volatile fields and concurrent
 * sets, not from a marshalling boundary.
 */
public final class AgentEventListener implements ServerEventListener {

    private final AgentRuntime runtime;
    private final NetworkUi ui;
    private final JoinController join;

    public AgentEventListener(AgentRuntime runtime, NetworkUi ui, JoinController join) {
        this.runtime = runtime;
        this.ui = ui;
        this.join = join;
    }

    @Override
    public void onFriendRequest(UUID requestId, Dtos.UserDto fromUser) {
        String name = fromUser != null ? fromUser.username() : "?";
        ui.toast(Lang.t("loontail.network.toast.friend_request"),
                Lang.t("loontail.network.toast.friend_request.body", name));
        ui.refresh();
    }

    @Override
    public void onFriendRequestAccepted(UUID requestId, Dtos.UserDto byUser) {
        String name = byUser != null ? byUser.username() : "?";
        ui.toast(Lang.t("loontail.network.toast.friend_accepted"),
                Lang.t("loontail.network.toast.friend_accepted.body", name));
        ui.refresh();
    }

    @Override
    public void onJoinRequest(UUID requestId, UUID worldSessionId, Dtos.UserDto fromUser) {
        String name = fromUser != null ? fromUser.username() : "?";
        ui.toast(Lang.t("loontail.network.toast.join_request"),
                Lang.t("loontail.network.toast.join_request.body", name));
        ui.refresh();
    }

    @Override
    public void onJoinRequestAccepted(UUID requestId, Dtos.JoinTicketDto ticket) {
        ui.toast(Lang.t("loontail.network.toast.join_accepted"),
                Lang.t("loontail.network.toast.join_accepted.body"));
        ui.clearPendingJoins();
        if (ticket != null) {
            join.requestConnect(ticket, null);
        }
    }

    @Override
    public void onJoinRequestDeclined(UUID requestId) {
        ui.toast(Lang.t("loontail.network.toast.join_declined"),
                Lang.t("loontail.network.toast.join_declined.body"));
        ui.clearPendingJoins();
    }

    @Override
    public void onGuestArriving(UUID relaySessionId, UUID worldSessionId, Dtos.UserDto guestUser) {
        // Host side: bridge the incoming guest to our LAN world.
        runtime.relay().startHost(relaySessionId).exceptionally(error -> {
            AgentLog.RELAY.warn("Failed to open host relay tunnel", error);
            return null;
        });
        ui.refresh();
    }

    @Override
    public void onWorldInvite(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter, Dtos.UserDto host) {
        String from = inviter != null ? inviter.username() : (host != null ? host.username() : "?");
        ui.toast(Lang.t("loontail.network.toast.invite"),
                Lang.t("loontail.network.toast.invite.body", from));
        ui.refresh();
    }

    @Override
    public void onInviteApprovalRequest(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter,
                                        Dtos.UserDto invitee) {
        String inviterName = inviter != null ? inviter.username() : "?";
        String inviteeName = invitee != null ? invitee.username() : "?";
        ui.toast(Lang.t("loontail.network.toast.invite_approval"),
                Lang.t("loontail.network.toast.invite_approval.body", inviterName, inviteeName));
        ui.refresh();
    }

    @Override
    public void onFriendRequestDeclined(UUID requestId) {
        ui.refresh();
    }

    @Override
    public void onFriendRemoved(UUID userId) {
        ui.refresh();
    }

    @Override
    public void onPresenceUpdate(UUID userId) {
        ui.refresh();
    }

    @Override
    public void onWorldPolicyChanged(UUID worldSessionId, String invitePolicy) {
        join.onJoinedWorldPolicyChanged(worldSessionId, invitePolicy);
        ui.refresh();
    }
}
