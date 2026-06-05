package com.loontail.network.core.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import com.loontail.network.core.model.MinecraftSessionData;
import com.loontail.network.core.model.NetworkStatus;

import java.lang.reflect.Type;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Async HTTP client for the network service: the sole {@link NetworkApi}
 * implementation. Every call returns a {@link CompletableFuture}; nothing here
 * blocks the caller. Failures complete exceptionally with {@link ApiException}.
 */
public class NetworkApiClient implements NetworkApi {

    private static final Type LIST_FRIEND_PRESENCE =
            new TypeToken<List<Dtos.FriendPresenceDto>>() {
            }.getType();
    private static final Type LIST_SEARCH =
            new TypeToken<List<Dtos.SearchResultDto>>() {
            }.getType();
    private static final Type LIST_FRIEND_REQUEST =
            new TypeToken<List<Dtos.FriendRequestDto>>() {
            }.getType();
    private static final Type LIST_JOIN_REQUEST =
            new TypeToken<List<Dtos.JoinRequestDto>>() {
            }.getType();
    private static final Type LIST_INVITE =
            new TypeToken<List<Dtos.WorldInviteDto>>() {
            }.getType();

    private final String baseUrl;
    private final Supplier<String> tokenSupplier;
    private final HttpClient httpClient;
    private final Gson gson = new Gson();

    public NetworkApiClient(String baseUrl, Supplier<String> tokenSupplier) {
        this.baseUrl = baseUrl;
        this.tokenSupplier = tokenSupplier;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    // --- Bootstrap & current user -----------------------------------------

    @Override
    public CompletableFuture<Dtos.BootstrapResponse> bootstrap(
            MinecraftSessionData session,
            String minecraftVersion,
            String modVersion,
            String loader) {
        JsonObject body = new JsonObject();
        body.addProperty("minecraftUuid", session.minecraftUuid());
        body.addProperty("username", session.username());
        if (session.accountType() != null) {
            body.addProperty("accountType", session.accountType());
        }
        body.addProperty("minecraftVersion", minecraftVersion);
        body.addProperty("modVersion", modVersion);
        body.addProperty("loader", loader);
        return request("POST", "/users/bootstrap", body.toString(), false,
                Dtos.BootstrapResponse.class);
    }

    // --- Friends -----------------------------------------------------------

    @Override
    public CompletableFuture<List<Dtos.SearchResultDto>> searchUsers(String query) {
        String path = "/users/search?q=" + urlEncode(query);
        return request("GET", path, null, true, LIST_SEARCH);
    }

    @Override
    public CompletableFuture<List<Dtos.FriendPresenceDto>> listFriends() {
        return request("GET", "/friends", null, true, LIST_FRIEND_PRESENCE);
    }

    @Override
    public CompletableFuture<Dtos.FriendRequestDto> sendFriendRequest(UUID toUserId) {
        String body = gson.toJson(Map.of("toUserId", toUserId.toString()));
        return request("POST", "/friends/requests", body, true, Dtos.FriendRequestDto.class);
    }

    @Override
    public CompletableFuture<List<Dtos.FriendRequestDto>> incomingFriendRequests() {
        return request("GET", "/friends/requests/incoming", null, true, LIST_FRIEND_REQUEST);
    }

    @Override
    public CompletableFuture<Dtos.FriendRequestDto> acceptFriendRequest(UUID requestId) {
        return request("POST", "/friends/requests/" + requestId + "/accept", null, true,
                Dtos.FriendRequestDto.class);
    }

    @Override
    public CompletableFuture<Dtos.FriendRequestDto> declineFriendRequest(UUID requestId) {
        return request("POST", "/friends/requests/" + requestId + "/decline", null, true,
                Dtos.FriendRequestDto.class);
    }

    @Override
    public CompletableFuture<Void> removeFriend(UUID userId) {
        return request("DELETE", "/friends/" + userId, null, true, Void.class);
    }

    // --- Presence ----------------------------------------------------------

    @Override
    public CompletableFuture<Dtos.StatusResponse> heartbeat() {
        return request("POST", "/presence/heartbeat", null, true, Dtos.StatusResponse.class);
    }

    @Override
    public CompletableFuture<Dtos.StatusResponse> setStatus(NetworkStatus status, UUID worldSessionId) {
        JsonObject body = new JsonObject();
        body.addProperty("status", status.wireValue());
        if (worldSessionId != null) {
            body.addProperty("currentWorldSessionId", worldSessionId.toString());
        }
        return request("POST", "/presence/status", body.toString(), true,
                Dtos.StatusResponse.class);
    }

    // --- World sessions ----------------------------------------------------

    @Override
    public CompletableFuture<Dtos.WorldSessionDto> createWorldSession(Integer maxPlayers) {
        JsonObject body = new JsonObject();
        if (maxPlayers != null) {
            body.addProperty("maxPlayers", maxPlayers);
        }
        return request("POST", "/world-sessions", body.toString(), true,
                Dtos.WorldSessionDto.class);
    }

    @Override
    public CompletableFuture<Dtos.WorldSessionDto> updateWorldSession(
            UUID id, Integer maxPlayers, String status, String invitePolicy) {
        JsonObject body = new JsonObject();
        if (maxPlayers != null) {
            body.addProperty("maxPlayers", maxPlayers);
        }
        if (status != null) {
            body.addProperty("status", status);
        }
        if (invitePolicy != null) {
            body.addProperty("invitePolicy", invitePolicy);
        }
        return request("PATCH", "/world-sessions/" + id, body.toString(), true,
                Dtos.WorldSessionDto.class);
    }

    @Override
    public CompletableFuture<Void> closeWorldSession(UUID id) {
        return request("DELETE", "/world-sessions/" + id, null, true, Void.class);
    }

    // --- Join --------------------------------------------------------------

    @Override
    public CompletableFuture<Dtos.JoinTicketDto> createJoinTicket(UUID worldSessionId) {
        return request("POST", "/world-sessions/" + worldSessionId + "/join-ticket", null, true,
                Dtos.JoinTicketDto.class);
    }

    @Override
    public CompletableFuture<Dtos.JoinRequestDto> createJoinRequest(UUID worldSessionId) {
        return request("POST", "/world-sessions/" + worldSessionId + "/join-requests", null, true,
                Dtos.JoinRequestDto.class);
    }

    @Override
    public CompletableFuture<List<Dtos.JoinRequestDto>> incomingJoinRequests() {
        return request("GET", "/join-requests/incoming", null, true, LIST_JOIN_REQUEST);
    }

    @Override
    public CompletableFuture<Dtos.JoinRequestDto> acceptJoinRequest(UUID id) {
        return request("POST", "/join-requests/" + id + "/accept", null, true,
                Dtos.JoinRequestDto.class);
    }

    @Override
    public CompletableFuture<Dtos.JoinRequestDto> declineJoinRequest(UUID id) {
        return request("POST", "/join-requests/" + id + "/decline", null, true,
                Dtos.JoinRequestDto.class);
    }

    // --- Invites -----------------------------------------------------------

    /** Invite a user to a world. May resolve to a pending host approval. */
    @Override
    public CompletableFuture<Dtos.WorldInviteDto> createInvite(UUID worldSessionId, UUID inviteeUserId) {
        String body = gson.toJson(Map.of("inviteeUserId", inviteeUserId.toString()));
        return request("POST", "/world-sessions/" + worldSessionId + "/invites", body, true,
                Dtos.WorldInviteDto.class);
    }

    /** Invites addressed to me that I can accept or decline. */
    @Override
    public CompletableFuture<List<Dtos.WorldInviteDto>> incomingInvites() {
        return request("GET", "/invites/incoming", null, true, LIST_INVITE);
    }

    /** Invites I sent that are still pending (or awaiting host approval). */
    @Override
    public CompletableFuture<List<Dtos.WorldInviteDto>> outgoingInvites() {
        return request("GET", "/invites/outgoing", null, true, LIST_INVITE);
    }

    /** Friend-of-friend invites to my world awaiting my approval as host. */
    @Override
    public CompletableFuture<List<Dtos.WorldInviteDto>> pendingApprovalInvites() {
        return request("GET", "/invites/pending-approval", null, true, LIST_INVITE);
    }

    /** Accept an invite; resolves with the join ticket to connect with. */
    @Override
    public CompletableFuture<Dtos.JoinTicketDto> acceptInvite(UUID id) {
        return request("POST", "/invites/" + id + "/accept", null, true, Dtos.JoinTicketDto.class);
    }

    @Override
    public CompletableFuture<Dtos.WorldInviteDto> declineInvite(UUID id) {
        return request("POST", "/invites/" + id + "/decline", null, true, Dtos.WorldInviteDto.class);
    }

    /** Host approves a friend-of-friend invite, releasing it to the invitee. */
    @Override
    public CompletableFuture<Dtos.WorldInviteDto> approveInvite(UUID id) {
        return request("POST", "/invites/" + id + "/approve", null, true, Dtos.WorldInviteDto.class);
    }

    @Override
    public CompletableFuture<Void> revokeInvite(UUID id) {
        return request("DELETE", "/invites/" + id, null, true, Void.class);
    }

    // --- Internals ---------------------------------------------------------

    private <T> CompletableFuture<T> request(
            String method, String path, String jsonBody, boolean auth, Type responseType) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(15));

        if (auth) {
            String token = tokenSupplier.get();
            if (token != null && !token.isBlank()) {
                builder.header("Authorization", "Bearer " + token);
            }
        }

        BodyPublisher publisher;
        if (jsonBody != null) {
            builder.header("Content-Type", "application/json");
            publisher = BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8);
        } else {
            publisher = BodyPublishers.noBody();
        }
        builder.method(method, publisher);

        return httpClient.sendAsync(builder.build(), BodyHandlers.ofString(StandardCharsets.UTF_8))
                .thenApply(response -> this.<T>handleResponse(response, responseType));
    }

    private <T> T handleResponse(HttpResponse<String> response, Type responseType) {
        int status = response.statusCode();
        String body = response.body();
        if (status >= 200 && status < 300) {
            if (responseType == Void.class) {
                return null;
            }
            try {
                return gson.fromJson(body, responseType);
            } catch (JsonParseException ex) {
                throw new ApiException(status, "invalid response from service");
            }
        }
        throw parseError(status, body);
    }

    private ApiException parseError(int status, String body) {
        try {
            JsonObject root = gson.fromJson(body, JsonObject.class);
            if (root != null && root.has("error")) {
                JsonObject error = root.getAsJsonObject("error");
                String message = error.has("message")
                        ? error.get("message").getAsString()
                        : "request failed";
                return new ApiException(status, message);
            }
        } catch (RuntimeException ignored) {
            // Fall through to a generic error below.
        }
        return new ApiException(status, "request failed with status " + status);
    }

    private static String urlEncode(String value) {
        return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
