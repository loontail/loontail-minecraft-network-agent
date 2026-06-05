package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.Lang;
import com.loontail.network.agent.minecraft.MinecraftBridge;

import java.util.List;

/**
 * The overlay's world-management controller: thin, best-effort wrappers over the
 * {@link MinecraftBridge} for the hosted local world — read the connected players,
 * read/toggle the vanilla "allow cheats" flag, and op/de-op or kick a player. Each
 * reads the integrated server fresh; a mutation refreshes the overlay's data so the
 * UI reflects the change. Used by the {@link WorldModal}.
 */
final class WorldControls {

    private final MinecraftBridge bridge;
    private final NetworkOverlay overlay;

    WorldControls(MinecraftBridge bridge, NetworkOverlay overlay) {
        this.bridge = bridge;
        this.overlay = overlay;
    }

    /** The local integrated server, or {@code null} if not hosting / unavailable. */
    private Object serverOrNull() {
        try {
            return bridge.singleplayerServer(bridge.minecraft());
        } catch (Throwable failure) {
            return null;
        }
    }

    /** The players connected to the local world ({name, uuid, op}); best-effort. */
    List<String[]> worldPlayers() {
        return bridge.worldPlayers(serverOrNull());
    }

    /** Whether the hosted world allows all players to use commands (vanilla cheats). */
    boolean cheatsAllowed() {
        return bridge.cheatsAllowed(serverOrNull());
    }

    void setCheatsAllowed(boolean allow) {
        bridge.setCheatsAllowed(serverOrNull(), allow);
    }

    /** Grant or revoke operator status for a connected player, then refresh. */
    void setPlayerOp(String uuid, boolean op) {
        bridge.setPlayerOp(serverOrNull(), uuid, op);
        overlay.reload();
    }

    /** Disconnect a connected player from the hosted world, then refresh. */
    void kickPlayer(String uuid) {
        bridge.kickPlayer(serverOrNull(), uuid, Lang.t("loontail.network.manage.kick_reason"));
        overlay.reload();
    }
}
