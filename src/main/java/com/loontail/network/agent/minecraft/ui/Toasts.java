package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentLog;
import com.loontail.network.agent.minecraft.MinecraftBridge;

import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Queues toast notifications and flushes them to Minecraft's {@code SystemToast} on
 * the client thread. Network callbacks (any thread) enqueue; the flush hops each
 * toast onto the client thread so it never touches Minecraft off-thread. Before the
 * bridge is ready, queued toasts are logged instead.
 */
final class Toasts {

    private final MinecraftBridge bridge;
    private final ConcurrentLinkedQueue<String[]> queue = new ConcurrentLinkedQueue<>();

    Toasts(MinecraftBridge bridge) {
        this.bridge = bridge;
    }

    /** Enqueue a toast and flush what is pending. */
    void enqueue(String title, String body) {
        queue.add(new String[]{title, body == null ? "" : body});
        flush();
    }

    /** Dispatch pending toasts to the client thread (or log them if the bridge isn't ready). */
    void flush() {
        if (!bridge.isReady()) {
            String[] entry;
            while ((entry = queue.poll()) != null) {
                AgentLog.UI.info(entry[0] + (entry[1].isEmpty() ? "" : " - " + entry[1]));
            }
            return;
        }
        try {
            Object minecraft = bridge.minecraft();
            String[] entry;
            while ((entry = queue.poll()) != null) {
                final String title = entry[0];
                final String body = entry[1];
                bridge.execute(minecraft, () -> {
                    try {
                        bridge.toast(minecraft, title, body);
                    } catch (Throwable failure) {
                        AgentLog.UI.debug("toast failed: " + failure);
                    }
                });
            }
        } catch (Throwable failure) {
            AgentLog.UI.debug("toast dispatch failed: " + failure);
        }
    }
}
