package com.loontail.network.core.api;

import com.loontail.network.core.model.MinecraftSessionData;
import com.loontail.network.core.model.NetworkStatus;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The network service port: every REST call presence/join/UI make, expressed as
 * an interface so those services depend on a contract rather than the concrete
 * {@link NetworkApiClient} (the sole {@code HttpClient}-backed implementation).
 * This lets tests substitute a recording fake without constructing a live client
 * (ADR-0007).
 *
 * <p>Every method returns a {@link CompletableFuture}; nothing here blocks the
 * caller. Failures complete exceptionally with {@link ApiException}.
 */
public interface NetworkApi {

    // --- Bootstrap & current user -----------------------------------------

    CompletableFuture<Dtos.BootstrapResponse> bootstrap(
            MinecraftSessionData session,
            String minecraftVersion,
            String modVersion,
            String loader);

    // --- Friends -----------------------------------------------------------

    CompletableFuture<List<Dtos.SearchResultDto>> searchUsers(String query);

    CompletableFuture<List<Dtos.FriendPresenceDto>> listFriends();

    CompletableFuture<Dtos.FriendRequestDto> sendFriendRequest(UUID toUserId);

    CompletableFuture<List<Dtos.FriendRequestDto>> incomingFriendRequests();

    CompletableFuture<Dtos.FriendRequestDto> acceptFriendRequest(UUID requestId);

    CompletableFuture<Dtos.FriendRequestDto> declineFriendRequest(UUID requestId);

    CompletableFuture<Void> removeFriend(UUID userId);

    // --- Presence ----------------------------------------------------------

    CompletableFuture<Dtos.StatusResponse> heartbeat();

    CompletableFuture<Dtos.StatusResponse> setStatus(NetworkStatus status, UUID worldSessionId);

    // --- World sessions ----------------------------------------------------

    CompletableFuture<Dtos.WorldSessionDto> createWorldSession(Integer maxPlayers);

    CompletableFuture<Dtos.WorldSessionDto> updateWorldSession(
            UUID id, Integer maxPlayers, String status, String invitePolicy);

    CompletableFuture<Void> closeWorldSession(UUID id);

    // --- Join --------------------------------------------------------------

    CompletableFuture<Dtos.JoinTicketDto> createJoinTicket(UUID worldSessionId);

    CompletableFuture<Dtos.JoinRequestDto> createJoinRequest(UUID worldSessionId);

    CompletableFuture<List<Dtos.JoinRequestDto>> incomingJoinRequests();

    CompletableFuture<Dtos.JoinRequestDto> acceptJoinRequest(UUID id);

    CompletableFuture<Dtos.JoinRequestDto> declineJoinRequest(UUID id);

    // --- Invites -----------------------------------------------------------

    CompletableFuture<Dtos.WorldInviteDto> createInvite(UUID worldSessionId, UUID inviteeUserId);

    CompletableFuture<List<Dtos.WorldInviteDto>> incomingInvites();

    CompletableFuture<List<Dtos.WorldInviteDto>> outgoingInvites();

    CompletableFuture<List<Dtos.WorldInviteDto>> pendingApprovalInvites();

    CompletableFuture<Dtos.JoinTicketDto> acceptInvite(UUID id);

    CompletableFuture<Dtos.WorldInviteDto> declineInvite(UUID id);

    CompletableFuture<Dtos.WorldInviteDto> approveInvite(UUID id);

    CompletableFuture<Void> revokeInvite(UUID id);
}
