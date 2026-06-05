package com.loontail.network.agent.minecraft.version;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A parsed Minecraft launch version, reduced to what selecting a {@link VersionProfile}
 * and choosing a mapping source need. Three coexisting id families are recognised:
 *
 * <ul>
 *   <li><b>Release</b> — {@code 1.x[.y]} (the {@code 1.20.2 … 1.21.11} era), ordered by
 *       {@code release} then {@code patch}.</li>
 *   <li><b>Calendar</b> — {@code YY.drop[.patch]} and {@code YY.drop-snapshot/-pre/-rc-N}
 *       with {@code YY >= 26} (Minecraft's 2026 scheme). This era is <em>deobfuscated</em>
 *       (Mojang ships no {@code client_mappings} from {@code 26.1-snapshot-1} onward), so it
 *       is orderable on its own and a future calendar profile can claim it.</li>
 *   <li><b>Unknown</b> — old weekly snapshots ({@code 24w44a}), pre/rc of a release, blanks
 *       and junk. Assumed <em>newest</em>: such a launch is almost always a recent build and
 *       the agent degrades safely if a profile turns out not to fit.</li>
 * </ul>
 *
 * <p>Ordering is by family (release &lt; calendar &lt; unknown) then the numeric parts — a
 * {@code releaseTime} proxy, so {@code 26.1} sorts after {@code 1.21.11} despite the smaller
 * leading number. Within an equal {@code year.drop.patch}, a calendar pre-release
 * ({@code -pre/-rc/-snapshot-N}) sorts just below its target patch, ordered by {@code N}
 * ({@code 26.1-pre-1 < 26.1-pre-9 < 26.1}).
 */
public final class McVersion implements Comparable<McVersion> {

    private enum Family { RELEASE, CALENDAR, UNKNOWN }

    private static final int NEWEST = Integer.MAX_VALUE;
    private static final Pattern RELEASE = Pattern.compile("^1\\.(\\d+)(?:\\.(\\d+))?$");
    private static final Pattern CALENDAR =
            Pattern.compile("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:-(?:snapshot|pre|rc)-(\\d+))?$");
    private static final Pattern WEEKLY = Pattern.compile("^(\\d\\d)w\\d\\d[a-z]$");

    /** Mojang dropped obfuscation at 26.1-snapshot-1; calendar year >= this is deobfuscated. */
    private static final int CALENDAR_DEOBFUSCATED_YEAR = 26;

    /**
     * A final (non-pre-release) build sorts above every pre-release of the same patch. A pre-release
     * carries its {@code -pre/-rc/-snapshot-N} ordinal ({@code >= 1}); this sentinel marks "no
     * pre-release suffix", so it ranks last within an equal {@code (family,major,minor,patch)} tuple.
     */
    private static final int FINAL_RELEASE = Integer.MAX_VALUE;

    private final Family family;
    private final int major;        // RELEASE: 1; CALENDAR: year; UNKNOWN: NEWEST
    private final int minor;        // RELEASE: release; CALENDAR: drop; UNKNOWN: 0
    private final int patch;        // RELEASE/CALENDAR patch (the TARGET patch for a calendar pre-release)
    private final int prerelease;   // pre/rc/snapshot ordinal; FINAL_RELEASE for a non-pre-release
    private final boolean deobfuscatedEra;
    private final String raw;

    private McVersion(Family family, int major, int minor, int patch, int prerelease,
            boolean deobfuscatedEra, String raw) {
        this.family = family;
        this.major = major;
        this.minor = minor;
        this.patch = patch;
        this.prerelease = prerelease;
        this.deobfuscatedEra = deobfuscatedEra;
        this.raw = raw;
    }

    /** Parse a launch version string. Never returns {@code null}. */
    public static McVersion parse(String versionString) {
        if (versionString == null || versionString.isBlank()) {
            return new McVersion(Family.UNKNOWN, NEWEST, 0, 0, FINAL_RELEASE, false, "unknown");
        }
        String trimmed = versionString.trim();

        Matcher release = RELEASE.matcher(trimmed);
        if (release.matches()) {
            int minor = Integer.parseInt(release.group(1));
            int patch = release.group(2) == null ? 0 : Integer.parseInt(release.group(2));
            return new McVersion(Family.RELEASE, 1, minor, patch, FINAL_RELEASE, false, trimmed);
        }

        Matcher calendar = CALENDAR.matcher(trimmed);
        if (calendar.matches() && Integer.parseInt(calendar.group(1)) >= CALENDAR_DEOBFUSCATED_YEAR) {
            int year = Integer.parseInt(calendar.group(1));
            int drop = Integer.parseInt(calendar.group(2));
            int patch = calendar.group(3) == null ? 0 : Integer.parseInt(calendar.group(3));
            int prerelease = calendar.group(4) == null ? FINAL_RELEASE : Integer.parseInt(calendar.group(4));
            return new McVersion(Family.CALENDAR, year, drop, patch, prerelease, true, trimmed);
        }

        // Unknown (assume newest). A 2026+ weekly snapshot is still the deobfuscated era.
        Matcher weekly = WEEKLY.matcher(trimmed);
        boolean weeklyDeobfuscated =
                weekly.matches() && Integer.parseInt(weekly.group(1)) >= CALENDAR_DEOBFUSCATED_YEAR;
        return new McVersion(Family.UNKNOWN, NEWEST, 0, 0, FINAL_RELEASE, weeklyDeobfuscated, trimmed);
    }

    /** True if this version is at least release {@code 1.<targetRelease>.<targetPatch>}. */
    public boolean isAtLeast(int targetRelease, int targetPatch) {
        return switch (family) {
            case RELEASE -> minor != targetRelease ? minor > targetRelease : patch >= targetPatch;
            case CALENDAR, UNKNOWN -> true; // newer than any 1.x threshold
        };
    }

    /**
     * True for the calendar-versioned, deobfuscated era (&ge; 26.1) — including a 2026+ weekly
     * snapshot — where Mojang ships no official mappings and the runtime is already Mojmap-named.
     */
    public boolean isDeobfuscatedRuntime() {
        return deobfuscatedEra;
    }

    /**
     * True if this version is at least calendar {@code <targetYear>.<targetDrop>}. The calendar-era
     * analogue of {@link #isAtLeast(int, int)}: it lets a second calendar profile carve a year/drop
     * window (D-addprofile for the 26.x+ era). RELEASE versions are never a calendar version, so they
     * answer false; UNKNOWN answers true to keep the "assume newest" stance.
     */
    public boolean isCalendarAtLeast(int targetYear, int targetDrop) {
        return switch (family) {
            case CALENDAR -> major != targetYear ? major > targetYear : minor >= targetDrop;
            case UNKNOWN -> true; // assume newest
            case RELEASE -> false;
        };
    }

    /** True for a known id family (a release or a calendar version), false for snapshots/junk. */
    public boolean isRecognised() {
        return family == Family.RELEASE || family == Family.CALENDAR;
    }

    private int familyRank() {
        return switch (family) {
            case RELEASE -> 0;
            case CALENDAR -> 1;
            case UNKNOWN -> 2;
        };
    }

    @Override
    public int compareTo(McVersion other) {
        int byFamily = Integer.compare(familyRank(), other.familyRank());
        if (byFamily != 0) {
            return byFamily;
        }
        int byMajor = Integer.compare(major, other.major);
        if (byMajor != 0) {
            return byMajor;
        }
        int byMinor = Integer.compare(minor, other.minor);
        if (byMinor != 0) {
            return byMinor;
        }
        int byPatch = Integer.compare(patch, other.patch);
        // Tie-break on the pre-release ordinal so a pre-release sorts just below its target patch
        // (26.1-pre-1 < 26.1-pre-9 < 26.1) while a final release (FINAL_RELEASE) ranks last.
        return byPatch != 0 ? byPatch : Integer.compare(prerelease, other.prerelease);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof McVersion version
                && version.family == family && version.major == major
                && version.minor == minor && version.patch == patch
                && version.prerelease == prerelease;
    }

    @Override
    public int hashCode() {
        return (((family.ordinal() * 31 + major) * 31 + minor) * 31 + patch) * 31 + prerelease;
    }

    @Override
    public String toString() {
        return raw;
    }
}
