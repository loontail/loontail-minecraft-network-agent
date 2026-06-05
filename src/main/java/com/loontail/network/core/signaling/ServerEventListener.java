package com.loontail.network.core.signaling;

import com.loontail.network.core.api.Dtos;

import java.util.UUID;

/**
 * Callbacks for events pushed by the service over the signaling WebSocket.
 * Implementations are responsible for marshalling any UI work onto the game
 * thread.
 */
public interface ServerEventListener {

    void onFriendRequest(UUID requestId, Dtos.UserDto fromUser);

    void onFriendRequestAccepted(UUID requestId, Dtos.UserDto byUser);

    void onJoinRequest(UUID requestId, UUID worldSessionId, Dtos.UserDto fromUser);

    void onJoinRequestAccepted(UUID requestId, Dtos.JoinTicketDto ticket);

    void onJoinRequestDeclined(UUID requestId);

    void onGuestArriving(UUID relaySessionId, UUID worldSessionId, Dtos.UserDto guestUser);

    /** A host (or friend-of-friend) invited this user to a world. */
    void onWorldInvite(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter, Dtos.UserDto host);

    /** A friend-of-friend invite to this host's world needs approval. */
    void onInviteApprovalRequest(UUID inviteId, UUID worldSessionId, Dtos.UserDto inviter,
                                 Dtos.UserDto invitee);

    /** A friend request this user sent was declined. */
    void onFriendRequestDeclined(UUID requestId);

    /** This user was removed from someone's friend list. */
    void onFriendRemoved(UUID userId);

    /** A friend's presence changed; reload the friends list. */
    void onPresenceUpdate(UUID userId);

    /** The host of a world we are a guest in changed its invite policy. */
    void onWorldPolicyChanged(UUID worldSessionId, String invitePolicy);
}
