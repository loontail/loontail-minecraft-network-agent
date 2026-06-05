package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

/**
 * DIRECT_CONNECT capability adapter: joins a friend's world over the relay loopback and
 * performs the terminal save-and-leave-to-title. Self-gating — {@link #connectToServer}
 * short-circuits on {@code supports(AUTO_JOIN)} before touching a binding and isolates
 * failures in its own {@code catch(Throwable)}. Reaches the CORE client handle through the
 * shared bindings (always resolved when the bridge is ready).
 *
 * <p>The full save-and-leave flow ({@code requestLeaveWithSave}) intrinsically spans two
 * groups — it reads the INTEGRATED_SERVER singleplayer server to halt+save it before
 * disconnecting — so the bridge aggregator coordinates that one method, calling
 * {@link #haltAndLeaveToTitle} here with the server it fetches from {@code HostOps}. This
 * adapter therefore only ever touches DIRECT_CONNECT (and CORE) refs.
 */
public final class JoinOps {

    private final MinecraftBindings bindings;

    public JoinOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    /**
     * Direct-connect Minecraft to {@code address} ({@code 127.0.0.1:<port>}). Must
     * run on the client thread; Minecraft's {@code ConnectScreen} drives the
     * transition from wherever the player currently is.
     */
    public void connectToServer(String address) {
        if (!bindings.supports(Capability.AUTO_JOIN)) {
            return;
        }
        try {
            Object minecraft = bindings.method(MemberRef.MINECRAFT_GET_INSTANCE).invoke(null);
            Object parent = bindings.field(MemberRef.MINECRAFT_SCREEN).get(minecraft);
            Object serverAddress = bindings.method(MemberRef.ADDRESS_PARSE).invoke(null, address);
            Object serverData = bindings.constructor(MemberRef.SERVER_DATA_CTOR)
                    .newInstance("Loontail Network", address, bindings.field(MemberRef.SERVER_TYPE_OTHER).get(null));
            bindings.method(MemberRef.CONNECT_START)
                    .invoke(null, parent, minecraft, serverAddress, serverData, false, null);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.warn("Auto Direct-Connect to " + address + " failed", failure);
        }
    }

    /** Whether the auto Direct-Connect group resolved (gates the aggregator's save-and-leave). */
    public boolean supportsAutoJoin() {
        return bindings.supports(Capability.AUTO_JOIN);
    }

    /**
     * The terminal save-and-leave steps once the integrated {@code server} has been located by the
     * aggregator: halt the server FIRST so it stops + saves (the trigger a bare disconnect lacks for
     * a LAN-published world — otherwise disconnect()'s teardown spin-wait waits on a server that
     * never shuts down), then the terminal {@code Minecraft.disconnect} closes the connection, waits
     * for shutdown, nulls the level, and shows the title. Touches only DIRECT_CONNECT refs; the
     * cross-group server read stays in the aggregator. Runs on the render thread (scheduled there by
     * the aggregator via {@code Minecraft.execute}).
     */
    public void haltAndLeaveToTitle(Object minecraft, Object server) {
        try {
            if (server != null) {
                bindings.method(MemberRef.MINECRAFT_SERVER_HALT).invoke(server, false);
            }
            Object title = bindings.constructor(MemberRef.TITLE_SCREEN_CTOR).newInstance();
            bindings.method(MemberRef.MINECRAFT_DISCONNECT_SCREEN).invoke(minecraft, title, false);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.warn("Save-and-leave failed", failure);
        }
    }
}
