package com.loontail.network.core.join;

import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.api.NetworkApiClient;
import com.loontail.network.core.relay.RelayManager;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Drives the two join paths:
 * <ul>
 *   <li><b>joinable</b> — get a ticket immediately and open a guest tunnel;</li>
 *   <li><b>inWorld</b> — send a join request and wait for the host to accept,
 *       after which the ticket arrives over signaling.</li>
 * </ul>
 * Each "connect" completes with the local loopback port Minecraft should Direct
 * Connect to.
 */
public class JoinService {

    private final NetworkApiClient api;
    private final RelayManager relay;

    public JoinService(NetworkApiClient api, RelayManager relay) {
        this.api = api;
        this.relay = relay;
    }

    /**
     * Joinable path: request the ticket only. Opening the tunnel + connecting
     * is deferred until the client has left its current world (see the client
     * tick handler), otherwise connecting from inside a singleplayer world
     * deadlocks the render thread.
     */
    public CompletableFuture<Dtos.JoinTicketDto> createDirectTicket(UUID worldSessionId) {
        return api.createJoinTicket(worldSessionId);
    }

    /** inWorld path: ask the host for approval. */
    public CompletableFuture<Dtos.JoinRequestDto> requestJoin(UUID worldSessionId) {
        return api.createJoinRequest(worldSessionId);
    }

    /** Open a guest tunnel for an already-issued ticket (e.g. after accept). */
    public CompletableFuture<Integer> connectWithTicket(Dtos.JoinTicketDto ticket) {
        return relay.startGuest(ticket.relaySessionId(), ticket.ticket());
    }
}
