package com.loontail.network.agent.minecraft.ops;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBindings;
import com.loontail.network.agent.minecraft.version.Capability;
import com.loontail.network.agent.minecraft.version.MemberRef;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * INTEGRATED_SERVER capability adapter: reads and drives the local singleplayer server —
 * open it to LAN, read the player roster, toggle cheats, op/kick players. The raw readers
 * ({@link #singleplayerServer}, {@link #serverIsPublished}, {@link #publishToLan}, …) throw and
 * are gated by the caller's {@code supports(WORLD_HOSTING)} precondition; the best-effort writers
 * and roster reads ({@link #worldPlayers}, {@link #cheatsAllowed}, {@link #setCheatsAllowed},
 * {@link #setPlayerOp}, {@link #kickPlayer}) self-gate on {@code supports(WORLD_HOSTING)} and
 * isolate failures in their own {@code catch(Throwable)}. Era-branches on
 * {@link MemberRef#PLAYER_NAME_AND_ID} ({@code has(...)}) between the 1.21.9+ {@code NameAndId}
 * operator principal and the older authlib {@code GameProfile}.
 *
 * <p>The mutating writers ({@link #setCheatsAllowed}, {@link #setPlayerOp}, {@link #kickPlayer})
 * are invoked from the render-thread click handlers but touch live {@code PlayerList} state, so
 * they marshal the lookup-and-mutate onto the integrated server's OWN event loop via
 * {@code MinecraftServer.execute(Runnable)} (audit mc-bridge#39). The roster read
 * ({@link #worldPlayers}) stays a best-effort cached snapshot read once per render pass.
 */
public final class HostOps {

    private final MinecraftBindings bindings;
    // why: MinecraftServer extends BlockableEventLoop (an Executor); execute(Runnable) is
    // unmapped and survives obfuscation. Resolved off the live server class once and cached so
    // the per-write reflective lookup isn't repeated; best-effort like the rest of this adapter.
    private volatile Method serverExecute;

    public HostOps(MinecraftBindings bindings) {
        this.bindings = bindings;
    }

    /**
     * Run {@code task} on the integrated server's own thread (its event loop), so a write to live
     * server state never races the tick from the render thread. Best-effort: if the executor can't
     * be resolved or rejects the task, the write silently no-ops (the adapter's standing contract).
     */
    private void runOnServerThread(Object server, Runnable task) {
        try {
            Method execute = serverExecute;
            if (execute == null) {
                execute = server.getClass().getMethod("execute", Runnable.class);
                serverExecute = execute;
            }
            execute.invoke(server, task);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("could not marshal onto the server thread: " + failure);
        }
    }

    /** The local integrated (singleplayer) server, or {@code null}. */
    public Object singleplayerServer(Object minecraft) throws Exception {
        return bindings.method(MemberRef.MINECRAFT_SINGLEPLAYER_SERVER).invoke(minecraft);
    }

    /** Whether the integrated server has been opened to LAN. */
    public boolean serverIsPublished(Object server) throws Exception {
        return (boolean) bindings.method(MemberRef.SERVER_IS_PUBLISHED).invoke(server);
    }

    /** The LAN port the integrated server is published on. */
    public int serverPort(Object server) throws Exception {
        return (int) bindings.method(MemberRef.SERVER_GET_PORT).invoke(server);
    }

    /** True once the client world, player and connection are all present. */
    public boolean inWorldReady(Object minecraft) throws Exception {
        return bindings.field(MemberRef.MINECRAFT_LEVEL).get(minecraft) != null
                && bindings.field(MemberRef.MINECRAFT_PLAYER).get(minecraft) != null
                && bindings.method(MemberRef.MINECRAFT_CONNECTION).invoke(minecraft) != null;
    }

    /** Whether the client is currently in a world (has a level loaded). */
    public boolean inWorld(Object minecraft) throws Exception {
        return bindings.field(MemberRef.MINECRAFT_LEVEL).get(minecraft) != null;
    }

    /** Open the world to LAN (the agent-native equivalent of clicking Open to LAN). */
    public boolean publishToLan(Object server, boolean allowCommands) throws Exception {
        Object gameType = bindings.method(MemberRef.SERVER_DEFAULT_GAME_TYPE).invoke(server);
        int port = (int) bindings.method(MemberRef.HTTP_AVAILABLE_PORT).invoke(null);
        return (boolean) bindings.method(MemberRef.SERVER_PUBLISH).invoke(server, gameType, allowCommands, port);
    }

    /**
     * Set the integrated server's authentication mode. {@code online=true} requires
     * authenticated sessions (production); {@code false} allows offline accounts to
     * join (development testing).
     */
    public void setServerOnlineMode(Object server, boolean online) throws Exception {
        bindings.method(MemberRef.SERVER_SET_ONLINE_MODE).invoke(server, online);
    }

    /**
     * The players currently connected to the integrated server, as
     * {@code {name, uuid, op}} triples ({@code op} is {@code "1"} when the player is a
     * world operator, else {@code "0"}). Best-effort and silent: returns an empty list
     * if the world isn't hosting or the server can't be read.
     *
     * <p>This is a best-effort cached snapshot the overlay reads once per render pass: it copies
     * the player list ({@code new ArrayList<>(list)}) so iterating it can't hit a concurrent
     * modification from the server thread. The read itself is unsynchronized (a stale frame is
     * harmless); the mutating op/kick/cheats writes, by contrast, are marshalled onto the server
     * thread (see {@link #runOnServerThread}).
     */
    public List<String[]> worldPlayers(Object server) {
        List<String[]> players = new ArrayList<>();
        if (server == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return players;
        }
        try {
            Object playerList = bindings.method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            Object raw = bindings.method(MemberRef.PLAYER_LIST_GET_PLAYERS).invoke(playerList);
            if (!(raw instanceof List<?> list)) {
                return players;
            }
            for (Object player : new ArrayList<>(list)) {
                Object principal = opPrincipal(player);
                String name;
                Object id;
                if (bindings.has(MemberRef.PLAYER_NAME_AND_ID)) {
                    // 1.21.9+: read off the Minecraft NameAndId record (mapped accessors). authlib's
                    // GameProfile became a record in 26.x, so getName()/getId() no longer exist there.
                    name = (String) bindings.method(MemberRef.NAME_AND_ID_NAME).invoke(principal);
                    id = bindings.method(MemberRef.NAME_AND_ID_ID).invoke(principal);
                } else {
                    // Pre-1.21.9: the principal is the authlib GameProfile (getName/getId).
                    name = (String) principal.getClass().getMethod("getName").invoke(principal);
                    id = principal.getClass().getMethod("getId").invoke(principal);
                }
                boolean op = (boolean) bindings.method(MemberRef.PLAYER_LIST_IS_OP)
                        .invoke(playerList, principal);
                players.add(new String[]{name, id == null ? null : id.toString(), op ? "1" : "0"});
            }
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("worldPlayers failed: " + failure);
        }
        return players;
    }

    /**
     * Whether the hosted world allows all players to use commands — the vanilla
     * "Allow Cheats" flag (independent of per-player operator status). Best-effort:
     * returns {@code false} if it can't be read.
     */
    public boolean cheatsAllowed(Object server) {
        if (server == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return false;
        }
        try {
            Object playerList = bindings.method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            return (boolean) bindings.method(MemberRef.PLAYER_LIST_IS_ALLOW_COMMANDS).invoke(playerList);
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("cheatsAllowed failed: " + failure);
            return false;
        }
    }

    /** Toggle the vanilla "Allow Cheats" flag for the hosted world (best-effort, server thread). */
    public void setCheatsAllowed(Object server, boolean allow) {
        if (server == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return;
        }
        runOnServerThread(server, () -> {
            try {
                Object playerList = bindings.method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
                bindings.method(MemberRef.PLAYER_LIST_SET_ALLOW_COMMANDS).invoke(playerList, allow);
            } catch (Throwable failure) {
                AgentLog.RUNTIME.debug("setCheatsAllowed failed: " + failure);
            }
        });
    }

    /** Grant or revoke operator status for a single connected player (best-effort, server thread). */
    public void setPlayerOp(Object server, String uuid, boolean op) {
        if (server == null || uuid == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return;
        }
        runOnServerThread(server, () -> {
            Object player = serverPlayer(server, uuid);
            if (player == null) {
                return;
            }
            try {
                Object playerList = bindings.method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
                bindings.method(op ? MemberRef.PLAYER_LIST_OP : MemberRef.PLAYER_LIST_DEOP)
                        .invoke(playerList, opPrincipal(player));
            } catch (Throwable failure) {
                AgentLog.RUNTIME.debug("setPlayerOp failed: " + failure);
            }
        });
    }

    /**
     * The principal {@code PlayerList.op/deop/isOp} expect for {@code player}: a {@code NameAndId}
     * from {@code Player.nameAndId()} on 1.21.9+, or the authlib {@code GameProfile} from
     * {@code getGameProfile()} before that. Both come from the same {@code ServerPlayer}, so the
     * argument type always matches the version's bound op/deop/isOp signature.
     */
    private Object opPrincipal(Object player) throws Exception {
        return bindings.has(MemberRef.PLAYER_NAME_AND_ID)
                ? bindings.method(MemberRef.PLAYER_NAME_AND_ID).invoke(player)
                : bindings.method(MemberRef.PLAYER_GAME_PROFILE).invoke(player);
    }

    /** Disconnect a single connected player from the hosted world (best-effort, server thread). */
    public void kickPlayer(Object server, String uuid, String reason) {
        if (server == null || uuid == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return;
        }
        runOnServerThread(server, () -> {
            Object player = serverPlayer(server, uuid);
            if (player == null) {
                return;
            }
            try {
                Object connection = bindings.field(MemberRef.SERVER_PLAYER_CONNECTION).get(player);
                Object message = bindings.method(MemberRef.COMPONENT_LITERAL)
                        .invoke(null, reason == null ? "" : reason);
                bindings.method(MemberRef.CONNECTION_DISCONNECT).invoke(connection, message);
            } catch (Throwable failure) {
                AgentLog.RUNTIME.debug("kickPlayer failed: " + failure);
            }
        });
    }

    /** The connected {@code ServerPlayer} for {@code uuid}, or {@code null}. */
    private Object serverPlayer(Object server, String uuid) {
        if (server == null || uuid == null || !bindings.supports(Capability.WORLD_HOSTING)) {
            return null;
        }
        try {
            Object playerList = bindings.method(MemberRef.SERVER_PLAYER_LIST).invoke(server);
            return bindings.method(MemberRef.PLAYER_LIST_GET_PLAYER).invoke(playerList, UUID.fromString(uuid));
        } catch (Throwable failure) {
            AgentLog.RUNTIME.debug("serverPlayer lookup failed: " + failure);
            return null;
        }
    }
}
