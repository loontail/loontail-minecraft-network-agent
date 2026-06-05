package com.loontail.network.core;

import java.util.concurrent.Executor;

/**
 * A single-threaded background executor for off-thread teardown — closing relay
 * sockets, retracting world advertisements, leaving a world with save — so the
 * Minecraft render/tick thread never blocks on socket or HTTP work.
 *
 * <p><strong>This is NOT a game-thread marshaller.</strong> The agent injects a plain
 * {@code loontail-core} daemon thread here; work submitted to it runs <em>off</em> the
 * render/tick thread.
 */
// why: the prior name ("MainThreadExecutor") and Javadoc claimed this marshals onto the
// game thread via Minecraft.execute — a contract lie (audit core-root#14). Nothing
// touching obfuscated Minecraft objects may run here: those objects are not safe to use
// off the render thread. To hop onto the game thread, use the reflective bridge's execute().
@FunctionalInterface
public interface BackgroundExecutor extends Executor {
}
