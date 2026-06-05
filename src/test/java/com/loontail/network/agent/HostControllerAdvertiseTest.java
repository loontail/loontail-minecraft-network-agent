package com.loontail.network.agent;

import org.junit.jupiter.api.Test;

import java.time.Clock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioral coverage for the {@link HostController} auto-LAN + advertise state machine carved out
 * of the former {@code AgentClient} (ADR-0015, the deferred-from-W6-T07 controller test). Drives
 * the readiness guard, the auto open-to-LAN, the network advertise on LAN-open (with the
 * production online-mode), and the retract on LAN-close, against fakes via
 * {@link JoinControllerFixture}. {@link JoinControllerFixture.DirectExecutor} runs the background
 * teardown inline so the close is observable synchronously.
 */
final class HostControllerAdvertiseTest {

    private HostController host(JoinControllerFixture f, boolean bootstrapped) {
        return new HostController(f.bridge, f.runtime, f.ui, Clock.systemUTC(),
                f.background, () -> bootstrapped);
    }

    @Test
    void anUnreadyBridgeMakesTheTickANoOp() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.ready = false;
        HostController host = host(f, true);

        host.onClientTick(f.controller);

        assertEquals(0, f.bridge.publishToLanCalls, "an unready bridge drives nothing");
        assertTrue(f.presence.openWorldCalls.isEmpty(), "no advertise on an unready bridge");
    }

    @Test
    void noWorldHostingSupportMakesTheTickANoOp() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.supportsWorldHosting = false;
        HostController host = host(f, true);

        host.onClientTick(f.controller);

        assertEquals(0, f.bridge.publishToLanCalls, "no WORLD_HOSTING → no host work");
    }

    @Test
    void aLoadedWorldIsAutoOpenedToLanOnce() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.server = new Object();
        f.bridge.inWorldReady = true;
        f.bridge.serverPublished = false;
        HostController host = host(f, false); // not bootstrapped: isolate the auto-LAN step

        host.onClientTick(f.controller);
        host.onClientTick(f.controller);

        assertEquals(1, f.bridge.publishToLanCalls, "auto open-to-LAN is attempted exactly once");
        assertTrue(f.bridge.serverPublished, "the world is now published to LAN");
    }

    @Test
    void anOpenLanWorldIsAdvertisedOnceInOnlineMode() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.server = new Object();
        f.bridge.serverPublished = true;
        f.bridge.serverPort = 25565;
        HostController host = host(f, true);

        host.onClientTick(f.controller);
        host.onClientTick(f.controller);

        assertEquals(1, f.presence.openWorldCalls.size(), "the world is advertised exactly once");
        assertEquals(25565, f.presence.openWorldCalls.get(0)[1], "advertised with the LAN port");
        assertEquals(Boolean.TRUE, f.bridge.lastOnlineMode,
                "production hosts in online-mode (devMode defaults false)");
        assertTrue(f.ui.refreshCalls >= 1, "the UI is refreshed after advertising");
    }

    @Test
    void closingTheLanWorldRetractsTheAdvertisementAndClosesTheHostRelay() {
        JoinControllerFixture f = new JoinControllerFixture();
        f.bridge.server = new Object();
        f.bridge.serverPublished = true;
        f.bridge.serverPort = 25565;
        HostController host = host(f, true);

        host.onClientTick(f.controller); // advertise
        assertEquals(1, f.presence.openWorldCalls.size(), "advertised first");

        // LAN play ends: the server is no longer published.
        f.bridge.serverPublished = false;
        host.onClientTick(f.controller);

        assertEquals(1, f.presence.closeWorldCalls, "the world session is closed on LAN-close");
        assertTrue(f.relay.closeHostCalls.get() >= 1, "the host relay is torn down");
    }
}
