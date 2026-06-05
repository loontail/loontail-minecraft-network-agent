package com.loontail.network.agent.minecraft.hooks;

import com.loontail.network.agent.HostController;
import com.loontail.network.agent.JoinController;

/**
 * The sole sanctioned static callback surface from the {@link ScreenTransformer}-injected bytecode
 * into the agent orchestrator (ADR-0010/0016). The injected {@code INVOKESTATIC} can only reach a
 * static, so exactly one static handle survives the composition-root injection — and it is this
 * thin type, kept apart from the (now-deleted) {@code AgentClient} orchestrator so the byte-stable
 * hook path is never thrashed by changes to the controllers behind it.
 *
 * <p>{@link LoontailHooks#onClientTick()} reaches {@link #get()} and drives a single tick entry:
 * {@link HostController#onClientTick(JoinController)} owns the readiness guard, the one
 * {@code Minecraft} fetch and the failure-streak, ticking the {@link JoinController} before the
 * host steps. The reference is published once at {@link #install} through a single
 * {@code volatile}; with nothing installed the tick is a no-op.
 */
public final class HookBridge {

    private static volatile HookBridge instance;

    private final HostController host;
    private final JoinController join;

    private HookBridge(HostController host, JoinController join) {
        this.host = host;
        this.join = join;
    }

    /** Publish the controllers the hook tick drives. Called once by the composition root. */
    public static void install(HostController host, JoinController join) {
        instance = new HookBridge(host, join);
    }

    public static HookBridge get() {
        return instance;
    }

    /** The single client-tick entry, driven from {@link LoontailHooks#onClientTick()}. */
    public void onClientTick() {
        host.onClientTick(join);
    }
}
