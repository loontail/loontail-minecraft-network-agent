package com.loontail.network.agent;

import com.loontail.network.core.model.MinecraftSessionData;

/**
 * The launch session read ONCE at startup and threaded from UI setup through to bootstrap, so
 * {@code sun.java.command} is tokenised a single time instead of on every bootstrap backoff
 * (audit agent-config). Immutable; a thin holder over {@link LaunchSession.Result}.
 */
record LaunchContext(LaunchSession.Result launch) {

    static LaunchContext read() {
        return new LaunchContext(LaunchSession.read());
    }

    boolean hasIdentity() {
        return launch.hasIdentity();
    }

    MinecraftSessionData session() {
        return launch.session();
    }

    String minecraftVersion() {
        return launch.minecraftVersion();
    }

    String gameDir() {
        return launch.gameDir();
    }
}
