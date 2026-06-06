package com.loontail.network.agent;

import com.loontail.network.core.model.Loader;

/**
 * This client's own (Minecraft version, mod loader), resolved once at startup. It is both
 * reported to the service at bootstrap and compared against a friend's reported identity to gate
 * world joins and invites (see {@link com.loontail.network.core.compat.Compatibility}).
 */
public record LocalIdentity(String minecraftVersion, Loader loader) {

    /** Resolve from the launch-detected Minecraft version and the {@link LoaderDetector}-detected loader. */
    public static LocalIdentity detect(String minecraftVersion) {
        return new LocalIdentity(minecraftVersion, LoaderDetector.detect());
    }
}
