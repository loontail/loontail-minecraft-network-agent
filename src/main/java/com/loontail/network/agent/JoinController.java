package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.ui.NetworkUiPort;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.core.api.Dtos;

import java.time.Clock;
import java.util.UUID;
import java.util.concurrent.Executor;

/**
 * The guest-join state machine carved out of the former {@code AgentClient} (ADR-0015): the
 * deferred Direct-Connect to a friend's world, the joined-world tracking, and the grace timeout.
 * Injected with the {@link McClient}, the {@code net-core} ports (via {@link AgentRuntime}), the
 * {@link NetworkUi}, a {@link Clock}, and the background {@link Executor}, so it is unit-testable
 * with fakes and no statics or live IO.
 *
 * <p>{@link #tick(Object)} runs every client tick (driven from the single tick entry, so the
 * tick-confined fields below carry no synchronization); {@link #requestConnect} is the
 * callback-thread entry that opens the guest tunnel. Behavior-equivalent to the pre-split
 * orchestrator — the epoch-record async-race fix is a separate task (W6-T09).
 */
public final class JoinController implements NetworkUiPort {

    // After the deferred Direct Connect is issued, how many ticks to wait for the
    // player to actually enter the friend's world before treating the join as
    // failed and clearing the "joined" state (~30s at 20 tps).
    private static final int JOIN_GRACE_TICKS = 600;

    private final McClient bridge;
    private final AgentRuntime runtime;
    private final NetworkUi ui;
    private final Executor background;
    // why: the injected time source the epoch-record grace timeout will read (W6-T09); this split
    // stays tick-counted (behavior-equivalent), so the clock is wired here but not yet consumed.
    private final Clock clock;

    private volatile UUID joinedWorldSessionId;
    private volatile boolean joinedWorldAllowsFoF;
    private volatile String pendingConnectAddress;
    private boolean enteredJoinedWorld; // render-thread-confined (tick only)
    private boolean leaveScheduled; // render-thread-confined (tick only)
    private int joinGraceTicks; // render-thread-confined (tick only)

    public JoinController(McClient bridge, AgentRuntime runtime, NetworkUi ui,
                          Clock clock, Executor background) {
        this.bridge = bridge;
        this.runtime = runtime;
        this.ui = ui;
        this.clock = clock;
        this.background = background;
    }

    /** Drive the deferred connect and the joined-world tracking for this tick. */
    public void tick(Object client) throws Exception {
        autoConnectIfPending(client);
        updateJoinedWorldState(client);
    }

    /**
     * Deferred auto Direct-Connect: connect to a friend's world only once the player
     * is at the menu. Connecting from inside one's own world deadlocks the
     * integrated-server teardown, exactly as the mod noted.
     */
    private void autoConnectIfPending(Object client) throws Exception {
        String address = pendingConnectAddress;
        if (address == null || !bridge.supports(Capability.AUTO_JOIN)) {
            return;
        }
        if (bridge.inWorld(client)) {
            // Can't Direct Connect from inside a world (the disconnect teardown spin-wait
            // deadlocks if run nested in the tick). Save + leave to the menu first, scheduled
            // on the BACKGROUND thread so Minecraft.execute enqueues it to run as the outermost
            // render-loop frame (like vanilla "Save and Quit"); the connect then fires next tick
            // at the menu. Done once per pending join.
            if (!leaveScheduled) {
                leaveScheduled = true;
                AgentLog.NETWORK.info("Saving and leaving your world to join a friend…");
                ui.toast(Lang.t("loontail.network.toast.leave_to_join"),
                        Lang.t("loontail.network.toast.leave_to_join.body"));
                background.execute(bridge::requestLeaveWithSave);
            }
            return;
        }
        leaveScheduled = false;
        pendingConnectAddress = null;
        joinGraceTicks = JOIN_GRACE_TICKS;
        AgentLog.NETWORK.info("Connecting to friend's world via " + address);
        bridge.connectToServer(address);
    }

    /**
     * Clear the joined-world state once the guest has actually entered a friend's
     * world and then left it (back at the menu), so the friend shows a Join button
     * again. We wait for the player to enter first so the connecting transition (no
     * level yet) isn't mistaken for leaving.
     */
    private void updateJoinedWorldState(Object client) throws Exception {
        if (joinedWorldSessionId == null) {
            enteredJoinedWorld = false;
            return;
        }
        // The connect is still deferred: the player is in their OWN world, waiting to
        // leave it. That world must NOT be mistaken for the friend's world — otherwise
        // reaching the menu would tear the guest tunnel down before the Direct Connect
        // can use it (the connection would be refused).
        if (pendingConnectAddress != null) {
            return;
        }
        if (bridge.inWorld(client)) {
            enteredJoinedWorld = true;
            return;
        }
        if (enteredJoinedWorld) {
            // Entered the friend's world and now left it → tear the join down.
            clearJoinedWorld();
        } else if (joinGraceTicks > 0 && --joinGraceTicks == 0) {
            // The Direct Connect was issued but never produced a world within the grace
            // window — it failed (host left, ticket expired, refused). Stop showing the
            // player as joined instead of leaving the state stuck "in world".
            AgentLog.NETWORK.warn("Join did not connect within grace; clearing join state");
            ui.toast(Lang.t("loontail.network.toast.join_failed"),
                    Lang.t("loontail.network.toast.join_failed.body"));
            clearJoinedWorld();
        }
    }

    /** Drop the joined-world state and close the guest tunnel (shared by leave + failure). */
    private void clearJoinedWorld() {
        joinedWorldSessionId = null;
        joinedWorldAllowsFoF = false;
        enteredJoinedWorld = false;
        leaveScheduled = false;
        joinGraceTicks = 0;
        background.execute(() -> runtime.relay().closeGuest());
        ui.refresh();
    }

    @Override
    public AgentRuntime runtime() {
        return runtime;
    }

    /**
     * Open a guest tunnel for a ticket and surface its loopback Direct-Connect
     * address. {@code label} is the friend/world name to show, or {@code null}.
     */
    @Override
    public void requestConnect(Dtos.JoinTicketDto ticket, String label) {
        if (ticket == null) {
            return;
        }
        runtime.join().connectWithTicket(ticket).whenComplete((port, error) -> {
            if (error == null && port != null) {
                joinedWorldSessionId = ticket.worldSessionId();
                joinedWorldAllowsFoF = ticket.allowsFriendOfFriend();
                enteredJoinedWorld = false;
                String address = "127.0.0.1:" + port;
                AgentLog.RELAY.info("Guest tunnel ready — connecting to " + address);
                // Auto Direct-Connect (the tick performs it once the player is
                // at the menu, i.e. not inside their own singleplayer world).
                pendingConnectAddress = address;
                ui.showJoinReady(label != null ? label : "world", address, ticket.worldSessionId());
                ui.refresh();
            } else {
                AgentLog.RELAY.warn("Failed to open guest tunnel", error);
                ui.toastError(error);
            }
        });
    }

    @Override
    public UUID joinedWorldSessionId() {
        return joinedWorldSessionId;
    }

    @Override
    public boolean joinedWorldAllowsFriendInvites() {
        return joinedWorldAllowsFoF;
    }

    public void onJoinedWorldPolicyChanged(UUID worldSessionId, String invitePolicy) {
        if (worldSessionId != null && worldSessionId.equals(joinedWorldSessionId)) {
            joinedWorldAllowsFoF = "friends_of_friends".equals(invitePolicy);
        }
    }
}
