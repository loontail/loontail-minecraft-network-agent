package com.loontail.network.core.compat;

import com.loontail.network.core.model.Loader;

import java.util.Locale;

/**
 * Decides whether two players can join the same world. Minecraft's multiplayer handshake
 * requires both ends to share a protocol version and a compatible mod set; the conservative
 * MVP proxy for that is <em>identical Minecraft version AND identical mod loader</em>. The rule
 * is deliberately strict (no false-positive joins): a blocked-but-would-have-worked pairing is
 * a minor annoyance, an allowed-but-incompatible join is an immediate disconnect / broken world.
 *
 * <p>An {@link Loader#UNKNOWN} loader on either side can't be verified, so it never matches —
 * the join is blocked and the UI shows "Unknown loader". Versions are compared as exact
 * (case-insensitive, trimmed) strings; an absent version on either side is treated as a mismatch.
 */
public final class Compatibility {

    /** Why a pairing is (in)compatible. */
    public enum Reason {
        COMPATIBLE,
        /** One side's loader is unknown/unreported, so compatibility can't be confirmed. */
        UNKNOWN_LOADER,
        VERSION_MISMATCH,
        LOADER_MISMATCH
    }

    public record Verdict(boolean compatible, Reason reason) {
        public static final Verdict OK = new Verdict(true, Reason.COMPATIBLE);
    }

    private Compatibility() {
    }

    /**
     * Check the local player against a remote player. A {@code null} loader is treated as
     * {@link Loader#UNKNOWN} (e.g. a legacy peer that reported no loader), which blocks the join.
     */
    public static Verdict check(String localVersion, Loader localLoader,
                                String remoteVersion, Loader remoteLoader) {
        Loader local = localLoader == null ? Loader.UNKNOWN : localLoader;
        Loader remote = remoteLoader == null ? Loader.UNKNOWN : remoteLoader;
        if (local == Loader.UNKNOWN || remote == Loader.UNKNOWN) {
            return new Verdict(false, Reason.UNKNOWN_LOADER);
        }
        if (!sameVersion(localVersion, remoteVersion)) {
            return new Verdict(false, Reason.VERSION_MISMATCH);
        }
        if (local != remote) {
            return new Verdict(false, Reason.LOADER_MISMATCH);
        }
        return Verdict.OK;
    }

    private static boolean sameVersion(String a, String b) {
        String left = normalize(a);
        return !left.isEmpty() && left.equals(normalize(b));
    }

    private static String normalize(String version) {
        return version == null ? "" : version.trim().toLowerCase(Locale.ROOT);
    }
}
