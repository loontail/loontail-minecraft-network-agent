package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.test.Assert;

/**
 * Profile selection and current version coverage. The "not supported below 1.20.2"
 * assertions document today's coverage window — when a legacy profile is added,
 * update them (intentionally brittle, so coverage changes are deliberate).
 */
public final class VersionProfilesTest {

    public static void run() {
        VersionProfile current = VersionProfiles.select(McVersion.parse("1.21.4"));
        Assert.notNull(current, "1.21.4 selects a profile");
        Assert.equals("modern-1.20.2+", current.id(), "1.21.4 selects the modern profile");

        Assert.notNull(VersionProfiles.select(McVersion.parse("1.20.2")), "1.20.2 (boundary) supported");
        Assert.notNull(VersionProfiles.select(McVersion.parse("1.21")), "1.21 supported");

        // Per-window profile selection (each owns its versions before the broad modern fallback).
        Assert.equals("modern-1.20.2+", VersionProfiles.select(McVersion.parse("1.21.5")).id(),
                "1.21.5 still on the modern (Function blit / 3D pose) profile");
        Assert.equals("modern-1.21.6-1.21.8", VersionProfiles.select(McVersion.parse("1.21.6")).id(),
                "1.21.6 selects the RenderPipeline/2D-pose profile");
        Assert.equals("modern-1.21.6-1.21.8", VersionProfiles.select(McVersion.parse("1.21.8")).id(),
                "1.21.8 selects the RenderPipeline/2D-pose profile");
        Assert.equals("modern-1.21.9-1.21.10", VersionProfiles.select(McVersion.parse("1.21.9")).id(),
                "1.21.9 selects the event-input/async-skin/NameAndId profile");
        Assert.equals("modern-1.21.9-1.21.10", VersionProfiles.select(McVersion.parse("1.21.10")).id(),
                "1.21.10 selects the event-input/async-skin/NameAndId profile");
        Assert.equals("modern-1.21.11+", VersionProfiles.select(McVersion.parse("1.21.11")).id(),
                "1.21.11 selects the Identifier profile");
        Assert.equals("modern-1.21.11+", VersionProfiles.select(McVersion.parse("1.22")).id(),
                "future 1.22 falls to the newest release profile");
        Assert.equals("nextgen-26.1+", VersionProfiles.select(McVersion.parse("26.1")).id(),
                "26.1 selects the deobfuscated calendar profile");
        Assert.equals("nextgen-26.1+", VersionProfiles.select(McVersion.parse("26.1.2")).id(),
                "26.1.2 selects the deobfuscated calendar profile");
        // Selection is driven by supports() alone, so the new compareTo pre-release tie-break does
        // not shift it: a calendar pre-release still resolves to the deobfuscated profile, and a
        // release-era pre-release still falls to the newest-release fallback.
        Assert.equals("nextgen-26.1+", VersionProfiles.select(McVersion.parse("26.1-pre-3")).id(),
                "26.1-pre-3 still selects the deobfuscated calendar profile");
        Assert.equals("modern-1.21.11+", VersionProfiles.select(McVersion.parse("1.21.4-pre1")).id(),
                "1.21.4-pre1 (unknown) still falls to the newest-release profile");

        // Forward-compatible: future releases + snapshots are already claimed.
        Assert.notNull(VersionProfiles.select(McVersion.parse("1.22")), "future 1.22 claimed");
        Assert.notNull(VersionProfiles.select(McVersion.parse("1.40.0")), "far-future 1.40 claimed");
        Assert.notNull(VersionProfiles.select(McVersion.parse("25w10a")), "snapshot claimed (newest)");

        // Current legacy coverage boundary (update when legacy profiles are added).
        Assert.isNull(VersionProfiles.select(McVersion.parse("1.20.1")), "1.20.1 not yet supported");
        Assert.isNull(VersionProfiles.select(McVersion.parse("1.16.5")), "1.16.5 not yet supported");
        Assert.isNull(VersionProfiles.select(McVersion.parse("1.8.9")), "1.8.9 not yet supported");
    }
}
