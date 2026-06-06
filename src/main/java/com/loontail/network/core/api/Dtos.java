package com.loontail.network.core.api;

import com.loontail.network.core.model.Loader;
import com.loontail.network.core.model.NetworkStatus;

import java.util.UUID;

/**
 * Data transfer objects mirroring the network service JSON contract. Grouped as
 * nested records so the API surface stays in one place; Gson maps each record
 * component to its camelCase JSON key.
 */
public final class Dtos {

    private Dtos() {
    }

    public record UserDto(
            UUID id,
            String minecraftUuid,
            String username,
            String avatarUrl,
            String skinHash
    ) {
    }

    public record BootstrapResponse(
            UserDto user,
            String token,
            String expiresAt
    ) {
    }

    public record StatusResponse(String status) {
    }

    /** GET /friends and /presence/friends: user fields are flattened in. */
    public record FriendPresenceDto(
            UUID id,
            String minecraftUuid,
            String username,
            String avatarUrl,
            String skinHash,
            String status,
            UUID currentWorldSessionId,
            String minecraftVersion,
            String loader
    ) {
        public NetworkStatus networkStatus() {
            return NetworkStatus.fromWire(status);
        }

        /** The friend's reported loader, or {@link Loader#UNKNOWN} when absent/unrecognized. */
        public Loader loaderValue() {
            return Loader.fromWire(loader);
        }
    }

    /** GET /users/search: flattened user plus relationship flags. */
    public record SearchResultDto(
            UUID id,
            String minecraftUuid,
            String username,
            String avatarUrl,
            String skinHash,
            boolean isFriend,
            boolean hasIncomingRequest,
            boolean hasOutgoingRequest
    ) {
    }

    public record FriendRequestDto(
            UUID id,
            String status,
            String createdAt,
            UserDto fromUser,
            UserDto toUser
    ) {
    }

    public record WorldSessionDto(
            UUID id,
            UUID hostUserId,
            String status,
            int maxPlayers,
            int currentPlayers,
            String invitePolicy,
            String createdAt,
            String closedAt
    ) {
        /** Defaults to host-only when the service omits the field. */
        public String invitePolicyOrDefault() {
            return invitePolicy == null ? "host_only" : invitePolicy;
        }
    }

    public record JoinTicketDto(
            String ticket,
            UUID relaySessionId,
            UUID worldSessionId,
            UUID hostUserId,
            String expiresAt,
            String invitePolicy,
            String hostMinecraftVersion,
            String hostLoader
    ) {
        /** Whether the joined world lets guests invite their own friends. */
        public boolean allowsFriendOfFriend() {
            return "friends_of_friends".equals(invitePolicy);
        }

        /** The host's reported loader, or {@link Loader#UNKNOWN} when absent/unrecognized. */
        public Loader hostLoaderValue() {
            return Loader.fromWire(hostLoader);
        }
    }

    public record JoinRequestDto(
            UUID id,
            String status,
            UUID worldSessionId,
            String createdAt,
            String expiresAt,
            UserDto requester,
            UserDto host
    ) {
    }

    /**
     * A world invite. {@code inviter} is whoever sent it (the host, or a friend
     * doing a friend-of-friend invite); {@code invitee} is the recipient.
     * {@code requiresHostApproval} is {@code true} while a friend-of-friend
     * invite is waiting for the host to approve it.
     */
    public record WorldInviteDto(
            UUID id,
            String status,
            UUID worldSessionId,
            String createdAt,
            String expiresAt,
            boolean requiresHostApproval,
            UserDto inviter,
            UserDto invitee,
            UserDto host
    ) {
    }
}
