package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.core.LoontailNetwork;
import com.loontail.network.core.api.Dtos;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import static com.loontail.network.agent.minecraft.ui.UiText.orEmpty;

/**
 * The UI's data model: the friend/request/invite lists, the search results and the
 * pending-action sets. Loads are async — every completion only mutates a volatile
 * field and signals {@code onChange} (mark-dirty); the render thread reads these
 * fields and rebuilds widgets on the next frame, so no network I/O ever touches the
 * render thread. Fields are package-private so the views and controller read them
 * directly.
 */
final class NetworkData {

    volatile List<Dtos.FriendPresenceDto> friends;
    volatile List<Dtos.FriendRequestDto> friendRequests;
    volatile List<Dtos.JoinRequestDto> joinRequests;
    volatile List<Dtos.WorldInviteDto> invites;
    volatile List<Dtos.WorldInviteDto> approvals;
    volatile List<Dtos.WorldInviteDto> outgoingInvites;
    volatile List<Dtos.SearchResultDto> searchResults;
    volatile boolean offline;
    volatile String query = "";

    // Touched from both the render thread and async callbacks — keep them concurrent.
    final Set<UUID> pendingInviteIds = ConcurrentHashMap.newKeySet();
    final Set<UUID> pendingJoinWorlds = ConcurrentHashMap.newKeySet();

    private final Runnable onChange;

    NetworkData(Runnable onChange) {
        this.onChange = onChange;
    }

    /** Kick off async refreshes of every list (results land via mark-dirty). */
    void load(LoontailNetwork network) {
        if (network == null) {
            return;
        }
        load(network.api().listFriends(), value -> friends = value);
        load(network.api().incomingFriendRequests(), value -> friendRequests = value);
        load(network.api().incomingJoinRequests(), value -> joinRequests = value);
        load(network.api().incomingInvites(), value -> invites = value);
        load(network.api().pendingApprovalInvites(), value -> approvals = value);
        load(network.api().outgoingInvites(), value -> {
            outgoingInvites = value;
            pendingInviteIds.clear();
        });
    }

    private <T> void load(CompletableFuture<List<T>> future, Consumer<List<T>> sink) {
        future.whenComplete((data, error) -> {
            if (error == null) {
                sink.accept(data);
                offline = false;
            } else {
                offline = true;
            }
            onChange.run();
        });
    }

    int inboxCount() {
        return orEmpty(friendRequests).size() + orEmpty(joinRequests).size()
                + orEmpty(invites).size() + orEmpty(approvals).size();
    }

    /**
     * Optimistically flip a search result's "request sent" flag without a reload.
     * Synchronized because the read-modify-write of {@code searchResults} can race
     * between the render thread and an HTTP completion thread.
     */
    synchronized void markOutgoingRequest(UUID userId, boolean value) {
        List<Dtos.SearchResultDto> current = searchResults;
        if (current == null) {
            return;
        }
        List<Dtos.SearchResultDto> updated = new java.util.ArrayList<>(current.size());
        for (Dtos.SearchResultDto result : current) {
            if (result.id().equals(userId)) {
                updated.add(new Dtos.SearchResultDto(result.id(), result.minecraftUuid(),
                        result.username(), result.avatarUrl(), result.skinHash(), result.isFriend(),
                        result.hasIncomingRequest(), value));
            } else {
                updated.add(result);
            }
        }
        searchResults = updated;
    }
}
