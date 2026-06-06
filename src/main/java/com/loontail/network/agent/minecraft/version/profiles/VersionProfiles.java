package com.loontail.network.agent.minecraft.version.profiles;

import com.loontail.network.agent.minecraft.version.McVersion;
import com.loontail.network.agent.minecraft.version.VersionProfile;

import java.util.List;

/**
 * The registry of known {@link VersionProfile}s. {@link #select(McVersion)} returns
 * the first profile that claims the given version, or {@code null} when none does
 * (the caller then disables the in-game UI and logs a warning — never a window).
 *
 * <p>Registering a new profile here is the <em>only</em> wiring needed to support a
 * new Minecraft version; profiles are tried in order, so list more specific (older,
 * narrower) profiles before the broad forward-compatible {@link Profile_1_20_2}.
 */
public final class VersionProfiles {

    private static final List<VersionProfile> PROFILES = List.of(
            // Narrower windows first, so each owns its versions before the broad modern
            // profile (1.20.2+) is reached. Newest/most-specific at the top.
            new Profile_26_1(),        // 26.1+ calendar: deobfuscated (identity) runtime
            new Profile_1_21_11(),  // 1.21.11+ releases: ResourceLocation→Identifier, no setFilter
            new Profile_1_21_9(),   // 1.21.9–1.21.10: event input, async skins, NameAndId ops
            new Profile_1_21_6(),   // 1.21.6–1.21.8: 2D pose, RenderPipeline blit
            new Profile_1_20_2());          // 1.20.2–1.21.5: 3D pose, Function blit, sync skin, GameProfile ops

    private VersionProfiles() {
    }

    /** Every registered profile, in selection order (newest/most-specific first). */
    public static List<VersionProfile> all() {
        return PROFILES;
    }

    /** The profile for {@code version}, or {@code null} if none supports it. */
    public static VersionProfile select(McVersion version) {
        for (VersionProfile profile : PROFILES) {
            if (profile.supports(version)) {
                return profile;
            }
        }
        return null;
    }
}
