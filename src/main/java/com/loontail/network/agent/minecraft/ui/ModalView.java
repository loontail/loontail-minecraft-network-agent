package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentRuntime;
import com.loontail.network.agent.LocalIdentity;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * The immutable per-frame projection a modal renders from (ADR-0018): the {@link NetworkData}
 * lists plus the controller-derived facts each modal reads — self name, connection/host flags,
 * the invite target, the joined-world ids, and the hosted-world player snapshot computed ONCE
 * per render pass (so the friends list never re-walks the integrated server, audit
 * mc-ui-overlay#51). The modals build their rows from this view-model alone, so row content is a
 * pure function of {@code (DTOs + facts)} and is testable with no Minecraft; the only impure
 * edge is the {@link ModalActions} the row clicks fire, captured here and run only on click.
 *
 * <p>{@code network} is carried solely so the deferred row actions can reach the api/join/presence
 * services; the row-content path reads the projected facts, never {@code network}, so a test
 * builds a view-model with a null network + a no-op actions and asserts the rows.
 */
record ModalView(
        AgentRuntime network,
        NetworkData data,
        String selfName,
        boolean authenticated,
        boolean hosting,
        boolean joinable,
        boolean friendOfFriend,
        boolean cheatsAllowed,
        boolean searchFocused,
        UUID inviteWorld,
        UUID joinedWorldSessionId,
        Set<String> worldPlayerNames,
        List<String[]> worldPlayers,
        LocalIdentity localIdentity,
        ModalActions actions) {
}
