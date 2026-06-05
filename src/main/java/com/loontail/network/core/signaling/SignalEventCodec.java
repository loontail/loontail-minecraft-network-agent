package com.loontail.network.core.signaling;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.diag.Log;

import java.util.UUID;

/**
 * Decodes a signaling text payload (or an already-parsed {@link JsonObject}) into a typed
 * {@link ServerEventListener} call. Split out of {@link SignalingClient} so the fail-soft dispatch
 * is unit-testable without poking the WebSocket {@code onText}/buffer path (ARCHITECTURE-TARGET §3.2,
 * audit core-signaling#9). {@link SignalingClient} keeps only transport, capped backoff, and the
 * frame buffer.
 *
 * <p>Fail-soft invariant (preserved verbatim from the prior in-client {@code dispatch}): a payload
 * that is not JSON, lacks a {@code type}, names an unknown type, or is missing a required field is
 * dropped (logged at debug) without throwing through the listener loop — the safe-mode guarantee
 * for untrusted server input.
 */
final class SignalEventCodec {

    private final Gson gson = new Gson();
    private final ServerEventListener listener;
    private final Log log;

    SignalEventCodec(ServerEventListener listener, Log log) {
        this.listener = listener;
        this.log = log;
    }

    /** Parse {@code payload} as a signaling event and route it; malformed payloads are dropped. */
    void dispatch(String payload) {
        try {
            dispatch(gson.fromJson(payload, JsonObject.class));
        } catch (RuntimeException ex) {
            log.debug("failed to handle signaling event: " + ex);
        }
    }

    /** Route an already-parsed event object; a {@code null}/typeless object is dropped. */
    void dispatch(JsonObject event) {
        try {
            if (event == null || !event.has("type")) {
                return;
            }
            switch (event.get("type").getAsString()) {
                case "friendRequest" -> listener.onFriendRequest(
                        uuid(event, "requestId"), user(event, "fromUser"));
                case "friendRequestAccepted" -> listener.onFriendRequestAccepted(
                        uuid(event, "requestId"), user(event, "byUser"));
                case "joinRequest" -> listener.onJoinRequest(
                        uuid(event, "requestId"), uuid(event, "worldSessionId"),
                        user(event, "fromUser"));
                case "joinRequestAccepted" -> listener.onJoinRequestAccepted(
                        uuid(event, "requestId"),
                        gson.fromJson(event.get("ticket"), Dtos.JoinTicketDto.class));
                case "joinRequestDeclined" -> listener.onJoinRequestDeclined(
                        uuid(event, "requestId"));
                case "guestArriving" -> listener.onGuestArriving(
                        uuid(event, "relaySessionId"), uuid(event, "worldSessionId"),
                        user(event, "guestUser"));
                case "worldInvite" -> listener.onWorldInvite(
                        uuid(event, "inviteId"), uuid(event, "worldSessionId"),
                        user(event, "inviter"), user(event, "host"));
                case "inviteApprovalRequest" -> listener.onInviteApprovalRequest(
                        uuid(event, "inviteId"), uuid(event, "worldSessionId"),
                        user(event, "inviter"), user(event, "invitee"));
                case "friendRequestDeclined" -> listener.onFriendRequestDeclined(
                        uuid(event, "requestId"));
                case "friendRemoved" -> listener.onFriendRemoved(uuid(event, "userId"));
                case "presenceUpdate" -> listener.onPresenceUpdate(uuid(event, "userId"));
                case "worldPolicyChanged" -> listener.onWorldPolicyChanged(
                        uuid(event, "worldSessionId"), event.get("invitePolicy").getAsString());
                default -> log.debug("unknown signaling event: " + event.get("type"));
            }
        } catch (RuntimeException ex) {
            log.debug("failed to handle signaling event: " + ex);
        }
    }

    private UUID uuid(JsonObject event, String key) {
        return UUID.fromString(event.get(key).getAsString());
    }

    private Dtos.UserDto user(JsonObject event, String key) {
        return gson.fromJson(event.get(key), Dtos.UserDto.class);
    }
}
