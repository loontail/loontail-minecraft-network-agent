package com.loontail.network.agent;

import com.loontail.network.agent.minecraft.McClient;
import com.loontail.network.agent.minecraft.ui.NetworkUi;
import com.loontail.network.agent.minecraft.ui.NetworkUiPort;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.core.api.Dtos;
import com.loontail.network.core.compat.Compatibility;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The guest-join state machine carved out of the former {@code AgentClient} (ADR-0015): the
 * deferred Direct-Connect to a friend's world, the joined-world tracking, and the grace timeout.
 * Injected with the {@link McClient}, the {@code net-core} ports (via {@link AgentRuntime}), the
 * {@link NetworkUi}, a {@link Clock}, and the background {@link Executor}, so it is unit-testable
 * with fakes and no statics or live IO.
 *
 * <p>{@link #tick(Object)} runs every client tick (driven from the single tick entry);
 * {@link #requestConnect} is the callback-thread entry that opens the guest tunnel. The whole
 * join state is one immutable {@link JoinState} record published through a single
 * {@link AtomicReference} and mutated only via {@code updateAndGet}, stamped with a monotonic
 * epoch: {@code requestConnect} captures the epoch before the async tunnel-open and applies its
 * result only if the live epoch still matches; any clear/reset bumps the epoch so a stale connect
 * callback no-ops instead of resurrecting a join a concurrent clear already wiped (audit
 * #20/#60, ADR-0009). The grace timeout is a {@link Clock} deadline so it is deterministically
 * testable.
 */
public final class JoinController implements NetworkUiPort {

    // After the deferred Direct Connect is issued, how long to wait for the player to actually
    // enter the friend's world before treating the join as failed and clearing the "joined"
    // state (~30s, the former 600 ticks at 20 tps).
    private static final Duration JOIN_GRACE = Duration.ofSeconds(30);

    /** The join state machine's phases (drives the tick transitions). */
    private enum Phase {
        /** Not joined into any world. */
        IDLE,
        /** Tunnel open; the auto Direct-Connect is deferred until the player is at the menu. */
        PENDING,
        /** Connect issued; waiting (within the grace window) for the player to enter the world. */
        WAITING,
        /** The player has entered the friend's world. */
        ENTERED
    }

    /**
     * The whole join state as one immutable record published atomically. {@code epoch} is the
     * resurrection guard: a clear/reset bumps it, and the {@code requestConnect} callback only
     * applies its result if the live epoch still matches the one captured at issue-time.
     * {@code pendingAddr} is the deferred Direct-Connect target; {@code leaveScheduled} guards the
     * one save-and-leave per pending join; {@code graceDeadlineMillis} is the {@link Clock}-based
     * connect deadline (0 when no grace window is running).
     */
    private record JoinState(long epoch, Phase phase, UUID worldSessionId, boolean allowsFoF,
                             String pendingAddr, boolean leaveScheduled, long graceDeadlineMillis) {
        static final JoinState IDLE = new JoinState(0, Phase.IDLE, null, false, null, false, 0);

        JoinState clearedAt(long nextEpoch) {
            return new JoinState(nextEpoch, Phase.IDLE, null, false, null, false, 0);
        }
    }

    private final McClient bridge;
    private final AgentRuntime runtime;
    private final NetworkUi ui;
    private final Executor background;
    private final Clock clock;

    private final AtomicReference<JoinState> state = new AtomicReference<>(JoinState.IDLE);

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
        JoinState current = state.get();
        if (current.pendingAddr() == null || !bridge.supports(Capability.AUTO_JOIN)) {
            return;
        }
        if (bridge.inWorld(client)) {
            // Can't Direct Connect from inside a world (the disconnect teardown spin-wait
            // deadlocks if run nested in the tick). Save + leave to the menu first, scheduled
            // on the BACKGROUND thread so Minecraft.execute enqueues it to run as the outermost
            // render-loop frame (like vanilla "Save and Quit"); the connect then fires next tick
            // at the menu. Done once per pending join.
            if (!current.leaveScheduled()) {
                state.updateAndGet(s -> s.epoch() == current.epoch()
                        ? new JoinState(s.epoch(), s.phase(), s.worldSessionId(), s.allowsFoF(),
                                s.pendingAddr(), true, s.graceDeadlineMillis())
                        : s);
                AgentLog.NETWORK.info("Saving and leaving your world to join a friend…");
                ui.toast(Lang.t("loontail.network.toast.leave_to_join"),
                        Lang.t("loontail.network.toast.leave_to_join.body"));
                background.execute(bridge::requestLeaveWithSave);
            }
            return;
        }
        String address = current.pendingAddr();
        long graceDeadline = clock.millis() + JOIN_GRACE.toMillis();
        state.updateAndGet(s -> s.epoch() == current.epoch()
                ? new JoinState(s.epoch(), Phase.WAITING, s.worldSessionId(), s.allowsFoF(),
                        null, false, graceDeadline)
                : s);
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
        JoinState current = state.get();
        if (current.phase() == Phase.IDLE) {
            return;
        }
        // The connect is still deferred: the player is in their OWN world, waiting to
        // leave it. That world must NOT be mistaken for the friend's world — otherwise
        // reaching the menu would tear the guest tunnel down before the Direct Connect
        // can use it (the connection would be refused).
        if (current.phase() == Phase.PENDING) {
            return;
        }
        if (bridge.inWorld(client)) {
            if (current.phase() != Phase.ENTERED) {
                state.updateAndGet(s -> s.epoch() == current.epoch()
                        ? new JoinState(s.epoch(), Phase.ENTERED, s.worldSessionId(), s.allowsFoF(),
                                s.pendingAddr(), s.leaveScheduled(), s.graceDeadlineMillis())
                        : s);
            }
            return;
        }
        if (current.phase() == Phase.ENTERED) {
            // Entered the friend's world and now left it → tear the join down.
            clearJoinedWorld();
        } else if (current.graceDeadlineMillis() > 0 && clock.millis() >= current.graceDeadlineMillis()) {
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
        // Bump the epoch so a connect success callback still in flight no-ops.
        state.updateAndGet(s -> s.clearedAt(s.epoch() + 1));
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
        // Authoritative compatibility gate: every join path (direct, invite-accept, request-accept)
        // converges here before the guest tunnel opens. The ticket carries the host's authoritative
        // version/loader, so an incompatible join is refused even if a stale UI let the click through.
        LocalIdentity me = runtime.localIdentity();
        Compatibility.Verdict verdict = Compatibility.check(me.minecraftVersion(), me.loader(),
                ticket.hostMinecraftVersion(), ticket.hostLoaderValue());
        if (!verdict.compatible()) {
            AgentLog.NETWORK.warn("Refusing join: incompatible with host (" + verdict.reason() + ")");
            ui.toast(Lang.t("loontail.network.toast.incompatible"),
                    CompatText.toastBody(verdict.reason(), ticket.hostMinecraftVersion(),
                            ticket.hostLoaderValue()));
            return;
        }
        long issued = state.get().epoch();
        runtime.join().connectWithTicket(ticket).whenComplete((port, error) -> {
            if (error == null && port != null) {
                // Apply only if no clear bumped the epoch since this connect was issued;
                // otherwise the concurrent clear won and this stale callback must no-op
                // (it would otherwise resurrect a join that was already torn down).
                String address = "127.0.0.1:" + port;
                boolean[] applied = {false};
                state.updateAndGet(s -> {
                    if (s.epoch() != issued) {
                        return s;
                    }
                    applied[0] = true;
                    return new JoinState(s.epoch(), Phase.PENDING, ticket.worldSessionId(),
                            ticket.allowsFriendOfFriend(), address, false, 0);
                });
                if (!applied[0]) {
                    AgentLog.RELAY.info("Guest tunnel ready but the join was cleared; closing it");
                    background.execute(() -> runtime.relay().closeGuest());
                    return;
                }
                AgentLog.RELAY.info("Guest tunnel ready — connecting to " + address);
                // Auto Direct-Connect (the tick performs it once the player is
                // at the menu, i.e. not inside their own singleplayer world).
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
        return state.get().worldSessionId();
    }

    @Override
    public boolean joinedWorldAllowsFriendInvites() {
        return state.get().allowsFoF();
    }

    public void onJoinedWorldPolicyChanged(UUID worldSessionId, String invitePolicy) {
        if (worldSessionId == null) {
            return;
        }
        boolean allowsFoF = "friends_of_friends".equals(invitePolicy);
        state.updateAndGet(s -> worldSessionId.equals(s.worldSessionId())
                ? new JoinState(s.epoch(), s.phase(), s.worldSessionId(), allowsFoF,
                        s.pendingAddr(), s.leaveScheduled(), s.graceDeadlineMillis())
                : s);
    }
}
