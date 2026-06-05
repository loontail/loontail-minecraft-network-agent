package com.loontail.network.agent.minecraft.ui;

import com.loontail.network.agent.AgentLog;

import java.util.UUID;

/**
 * A UI surface used when no graphical display is available (headless servers, or
 * {@code -Dloontail.network.headless=true}). It keeps the agent fully functional
 * for hosting/joining and logs notifications instead of showing a window, so the
 * game never depends on a display being present.
 */
public final class NoopNetworkUi implements NetworkUi {

    @Override
    public void onConnected(String username) {
        AgentLog.UI.info("Connected to the Loontail Network as " + username);
    }

    @Override
    public void onConnecting() {
        AgentLog.UI.info("Connecting to the Loontail Network...");
    }

    @Override
    public void refresh() {
        // Nothing to repaint without a window.
    }

    @Override
    public void toast(String title, String body) {
        AgentLog.UI.info(title + (body == null || body.isBlank() ? "" : " - " + body));
    }

    @Override
    public void toastError(Throwable error) {
        AgentLog.UI.warn("Network error", error);
    }

    @Override
    public void clearPendingJoins() {
    }

    @Override
    public void showJoinReady(String label, String address, UUID worldSessionId) {
        AgentLog.UI.info("Ready to join " + label + " — Direct Connect to " + address);
    }

    @Override
    public void hostingChanged() {
    }
}
