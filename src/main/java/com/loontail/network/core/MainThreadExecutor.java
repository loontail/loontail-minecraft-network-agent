package com.loontail.network.core;

import java.util.concurrent.Executor;

/**
 * Marshals work back onto the game thread. The Fabric layer implements this by
 * delegating to {@code MinecraftClient.getInstance()::execute}, so core code
 * can stay loader-agnostic while still updating UI safely.
 */
@FunctionalInterface
public interface MainThreadExecutor extends Executor {
}
