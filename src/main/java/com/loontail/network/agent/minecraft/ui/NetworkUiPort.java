package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.core.api.Dtos;

import java.util.UUID;

/**
 * The narrow data/action surface the in-game UI needs from the agent orchestrator (ADR-0018/0010).
 * Injected into {@link NetworkOverlay} at construction by the composition root, so the UI no longer
 * reaches UP into the orchestrator through a static accessor — the layering edge points down, into
 * the port, and the overlay's render/data paths stay isolatable behind a fake.
 *
 * <p>Exactly the methods the overlay + modals use: the wired {@link AgentRuntime} for network data,
 * the deferred-connect action, and the joined-world facts the friends list reads.
 */
public interface NetworkUiPort {

    /** The wired network graph the UI reads friend/presence/session data through, or {@code null}. */
    AgentRuntime runtime();

    /** Open a guest tunnel for a ticket; {@code label} is the friend/world name to show, or null. */
    void requestConnect(Dtos.JoinTicketDto ticket, String label);

    /** The world session the player is currently joined into (a friend's world), or {@code null}. */
    UUID joinedWorldSessionId();

    /** Whether the joined world lets the player invite their own friends (friends-of-friends). */
    boolean joinedWorldAllowsFriendInvites();
}
