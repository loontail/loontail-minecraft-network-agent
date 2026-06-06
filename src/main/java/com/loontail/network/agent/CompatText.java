package com.loontail.network.agent;

import com.loontail.network.core.compat.Compatibility.Reason;
import com.loontail.network.core.model.Loader;

/**
 * Localized, user-facing text for a compatibility {@link Reason}: the short status line shown on a
 * friend/invite row and the toast body shown when a join is refused. Centralized so the overlay and
 * the {@link JoinController} surface the same wording.
 */
public final class CompatText {

    private CompatText() {
    }

    /** A short label for a row's second line (e.g. "Unknown loader", "Different version"). */
    public static String shortLabel(Reason reason) {
        return switch (reason) {
            case UNKNOWN_LOADER -> Lang.t("loontail.network.compat.unknown");
            case VERSION_MISMATCH -> Lang.t("loontail.network.compat.version");
            case LOADER_MISMATCH -> Lang.t("loontail.network.compat.loader");
            case COMPATIBLE -> "";
        };
    }

    /** The toast body shown when a join is refused, naming the friend's reported setup when known. */
    public static String toastBody(Reason reason, String remoteVersion, Loader remoteLoader) {
        if (reason == Reason.UNKNOWN_LOADER) {
            return Lang.t("loontail.network.compat.unknown.body");
        }
        return Lang.t("loontail.network.compat.body", describe(remoteVersion, remoteLoader));
    }

    /** A compact "Loader version" description (e.g. "Fabric 1.21.5"). */
    public static String describe(String version, Loader loader) {
        Loader resolved = loader == null ? Loader.UNKNOWN : loader;
        String shownVersion = (version == null || version.isBlank()) ? "?" : version.trim();
        return resolved.displayName() + " " + shownVersion;
    }

    /**
     * A player's reported setup for a row's status line — "Fabric 1.21.5", "Vanilla 1.21.4", or
     * "Unknown loader 1.21.4" (the unknown part localized). Returns {@code null} when nothing was
     * reported (an older peer / pre-feature service), so the caller falls back to the status text.
     */
    public static String setupLabel(String version, Loader loader) {
        Loader resolved = loader == null ? Loader.UNKNOWN : loader;
        boolean hasVersion = version != null && !version.isBlank();
        if (resolved == Loader.UNKNOWN && !hasVersion) {
            return null;
        }
        String name = resolved == Loader.UNKNOWN
                ? Lang.t("loontail.network.compat.unknown")
                : resolved.displayName();
        return hasVersion ? name + " " + version.trim() : name;
    }
}
