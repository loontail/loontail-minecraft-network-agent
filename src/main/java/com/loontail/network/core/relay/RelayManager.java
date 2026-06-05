package com.loontail.network.core.relay;

import com.loontail.network.core.diag.Log;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Tracks active relay tunnels and exposes the guest/host entry points used by
 * the join flow. Relays are closed together when the player leaves a world or
 * disconnects from the network.
 */
public class RelayManager {

    private final HttpClient httpClient;
    private final String wsBaseUrl;
    private final Supplier<String> sessionTokenSupplier;
    private final IntSupplier lanPortSupplier;
    private final Log log;

    // Host bridges (serving this player's world) and guest tunnels (this player
    // joining a friend) are tracked separately: leaving your own world must tear
    // down only the host side, leaving an in-progress guest tunnel to a friend alive.
    private final CopyOnWriteArrayList<Runnable> hostClosers = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<Runnable> guestClosers = new CopyOnWriteArrayList<>();

    public RelayManager(String wsBaseUrl,
                        Supplier<String> sessionTokenSupplier,
                        IntSupplier lanPortSupplier,
                        Log log) {
        this.wsBaseUrl = wsBaseUrl;
        this.sessionTokenSupplier = sessionTokenSupplier;
        this.lanPortSupplier = lanPortSupplier;
        this.log = log;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    /**
     * Start a guest tunnel and return the local port to Direct Connect to.
     */
    public CompletableFuture<Integer> startGuest(UUID relaySessionId, String ticketToken) {
        GuestRelay relay = new GuestRelay(httpClient, wsBaseUrl, relaySessionId, ticketToken, log);
        return track(guestClosers, relay::close, relay.start());
    }

    /**
     * Start a host tunnel for an arriving guest, bridging to the LAN world.
     */
    public CompletableFuture<Void> startHost(UUID relaySessionId) {
        int lanPort = lanPortSupplier.getAsInt();
        if (lanPort <= 0) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("world is not open to LAN"));
        }
        String sessionToken = sessionTokenSupplier.get();
        HostRelay relay = new HostRelay(httpClient, wsBaseUrl, relaySessionId, sessionToken, lanPort, log);
        return track(hostClosers, relay::close, relay.start());
    }

    /**
     * Register a relay's closer, and drop it again if the relay fails to start — so failed
     * attempts don't accumulate in the closer list (which would otherwise grow until
     * {@link #closeAll()} is the only reclamation).
     */
    private <T> CompletableFuture<T> track(CopyOnWriteArrayList<Runnable> closers, Runnable closer,
                                           CompletableFuture<T> start) {
        closers.add(closer);
        return start.whenComplete((result, error) -> {
            if (error != null) {
                closers.remove(closer);
            }
        });
    }

    /** Register a raw guest closer. Package-private test seam; production goes through {@link #track}. */
    void register(Runnable closer) {
        guestClosers.add(closer);
    }

    /** The number of relay closers currently registered (test/diagnostic). */
    int openRelayCount() {
        return hostClosers.size() + guestClosers.size();
    }

    /** Close host bridges only — the player closed/left their own world. */
    public void closeHost() {
        drain(hostClosers);
    }

    /** Close guest tunnels only — the player left a friend's world (or the join failed). */
    public void closeGuest() {
        drain(guestClosers);
    }

    public void closeAll() {
        drain(hostClosers);
        drain(guestClosers);
    }

    private static void drain(CopyOnWriteArrayList<Runnable> closers) {
        // Snapshot-and-clear first so each closer runs exactly once even if teardown
        // (or a re-entrant close) registers or closes again concurrently.
        List<Runnable> pending = List.copyOf(closers);
        closers.removeAll(pending);
        for (Runnable closer : pending) {
            closer.run();
        }
    }
}
