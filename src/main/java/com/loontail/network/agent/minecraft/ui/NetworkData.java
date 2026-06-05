package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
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
 * field; the render thread reads these fields and rebuilds widgets on the next frame,
 * so no network I/O ever touches the render thread. The list/flag fields are
 * package-readable so the views and controller read them directly (lock-free); the
 * {@code query} + {@code searchResults} writes go through synchronized methods so the
 * optimistic "request sent" flip can't be lost to a concurrent result-set replacement.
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

    /** Kick off async refreshes of every list (each completion publishes to a volatile field). */
    void load(AgentRuntime network) {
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
        });
    }

    int inboxCount() {
        return orEmpty(friendRequests).size() + orEmpty(joinRequests).size()
                + orEmpty(invites).size() + orEmpty(approvals).size();
    }

    /** Append a typed character to the live query (atomic read-modify-write). */
    synchronized void appendQueryChar(char codePoint) {
        query = (query == null ? "" : query) + codePoint;
    }

    /** Drop the last character of the query, if any (atomic read-modify-write). */
    synchronized void backspaceQuery() {
        if (query != null && !query.isEmpty()) {
            query = query.substring(0, query.length() - 1);
        }
    }

    /**
     * Publish a fresh result set. Synchronized on the same monitor as
     * {@link #markOutgoingRequest} so a result-set replacement and an optimistic
     * "request sent" flip serialize — the optimistic update can never be lost to a
     * concurrent assignment from an HTTP completion thread (audit xcut-concurrency#61).
     */
    synchronized void setSearchResults(List<Dtos.SearchResultDto> results) {
        searchResults = results;
    }

    /** Drop the current results (the query is too short to search). */
    synchronized void clearSearchResults() {
        searchResults = null;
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
