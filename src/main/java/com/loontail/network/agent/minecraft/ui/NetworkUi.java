package com.loontail.network.agent.minecraft.ui;

import java.util.UUID;

/**
 * The presentation surface for the Loontail Network. The Fabric mod embedded this
 * into the title/pause menus via mixins; the agent embeds it the same way through
 * {@code InGameNetworkUi} (drawn inside Minecraft via instrumentation), or, when
 * the in-game UI cannot be set up, drops to a logging-only {@link NoopNetworkUi} —
 * never an external window. The orchestrator talks to this interface so the rest of
 * the agent is UI-agnostic.
 */
public interface NetworkUi {

    /** Bootstrap succeeded; the network is connected as {@code username}. */
    void onConnected(String username);

    /** Bootstrap is in progress / retrying. */
    void onConnecting();

    /** Reload data and repaint (called after actions and signaling events). */
    void refresh();

    /** Show a transient notification with a title and body. */
    void toast(String title, String body);

    /** Show an error notification derived from a failed async call. */
    void toastError(Throwable error);

    /** Pending outgoing join requests were resolved; re-enable their controls. */
    void clearPendingJoins();

    /**
     * A guest tunnel is ready: Minecraft can Direct Connect to {@code address}
     * ({@code 127.0.0.1:<port>}) to enter the friend's world.
     */
    void showJoinReady(String label, String address, UUID worldSessionId);

    /** Hosting state changed (world advertised or closed); refresh affordances. */
    void hostingChanged();
}
