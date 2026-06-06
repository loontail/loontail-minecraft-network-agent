package com.loontail.network.agent.minecraft.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Version parsing, ordering and the forward-compatible "newest" fallback. */
class McVersionTest {

    @Test
    void parsesOrdersAndFallsBackToNewest() {
        // Plain release.patch.
        McVersion current = McVersion.parse("1.21.4");
        assertTrue(current.isRecognised(), "1.21.4 is recognised");
        assertTrue(current.isAtLeast(20, 2), "1.21.4 >= 1.20.2");
        assertTrue(current.isAtLeast(21, 4), "1.21.4 >= 1.21.4");
        assertFalse(current.isAtLeast(21, 5), "1.21.4 is NOT >= 1.21.5");
        assertFalse(current.isAtLeast(22, 0), "1.21.4 is NOT >= 1.22");

        // release with no patch == .0
        McVersion noPatch = McVersion.parse("1.21");
        assertTrue(noPatch.isAtLeast(21, 0), "1.21 >= 1.21.0");
        assertFalse(noPatch.isAtLeast(21, 1), "1.21 is NOT >= 1.21.1");

        // Boundary of the modern profile.
        assertTrue(McVersion.parse("1.20.2").isAtLeast(20, 2), "1.20.2 is the boundary");
        assertFalse(McVersion.parse("1.20.1").isAtLeast(20, 2), "1.20.1 below boundary");
        assertFalse(McVersion.parse("1.19.4").isAtLeast(20, 2), "1.19.4 below boundary");

        // Snapshots / pre-releases / junk / null => "newest" (claimed by the open-ended profile).
        for (String odd : new String[] {"24w44a", "1.21.4-pre1", "1.21.4-rc1", "", "garbage", null}) {
            McVersion newest = McVersion.parse(odd);
            assertFalse(newest.isRecognised(), "not recognised: " + odd);
            assertTrue(newest.isAtLeast(20, 2), "newest >= modern boundary: " + odd);
            assertTrue(newest.isAtLeast(999, 999), "newest compares as max: " + odd);
        }

        // Future releases are >= the modern boundary (forward-compatible).
        assertTrue(McVersion.parse("1.22").isAtLeast(20, 2), "future 1.22 >= modern");
        assertTrue(McVersion.parse("1.30.7").isAtLeast(20, 2), "future 1.30.7 >= modern");

        // Calendar versions (2026+ scheme): a distinct, recognised, deobfuscated family.
        McVersion calendar = McVersion.parse("26.1");
        assertTrue(calendar.isRecognised(), "26.1 is recognised");
        assertTrue(calendar.isDeobfuscatedRuntime(), "26.1 is the deobfuscated era");
        assertTrue(calendar.isAtLeast(20, 2), "26.1 is claimed by the modern profile (>= 1.20.2)");
        assertTrue(McVersion.parse("26.1.2").isDeobfuscatedRuntime(), "26.1.2 is deobfuscated");
        assertTrue(McVersion.parse("26.2-pre-3").isDeobfuscatedRuntime(),
                "calendar pre-release is deobfuscated");
        assertFalse(McVersion.parse("1.21.11").isDeobfuscatedRuntime(), "1.21.11 is still obfuscated");
        assertTrue(McVersion.parse("26w14a").isDeobfuscatedRuntime(), "2026 weekly snapshot is deobfuscated");
        assertFalse(McVersion.parse("24w44a").isDeobfuscatedRuntime(), "2024 weekly snapshot is obfuscated");

        // Ordering.
        assertTrue(McVersion.parse("1.21.4").compareTo(McVersion.parse("1.21.5")) < 0, "1.21.4 < 1.21.5");
        assertTrue(McVersion.parse("1.22").compareTo(McVersion.parse("1.21.9")) > 0, "1.22 > 1.21.9");
        assertTrue(McVersion.parse("1.21").compareTo(McVersion.parse("1.21.0")) == 0, "1.21 == 1.21.0");
        // Calendar sorts after every 1.x (a releaseTime proxy, not lexical).
        assertTrue(McVersion.parse("1.21.11").compareTo(McVersion.parse("26.1")) < 0, "1.21.11 < 26.1");
        assertTrue(McVersion.parse("26.1").compareTo(McVersion.parse("26.1.2")) < 0, "26.1 < 26.1.2");
        assertTrue(McVersion.parse("26.1").compareTo(McVersion.parse("1.40.0")) > 0,
                "26.1 > 1.40.0 (calendar is newer than any 1.x)");
        assertEquals(McVersion.parse("1.21.4"), McVersion.parse("1.21.4"), "equal versions");
        assertTrue(McVersion.parse("1.21.4").hashCode() == McVersion.parse("1.21.4").hashCode(),
                "equal versions hash equally");

        // isCalendarAtLeast: the calendar-era analogue of isAtLeast (year/drop window).
        McVersion cal261 = McVersion.parse("26.1");
        assertTrue(cal261.isCalendarAtLeast(26, 1), "26.1 >= 26.1");
        assertFalse(cal261.isCalendarAtLeast(26, 2), "26.1 is NOT >= 26.2");
        assertFalse(cal261.isCalendarAtLeast(27, 0), "26.1 is NOT >= 27.0");
        assertTrue(McVersion.parse("26.2").isCalendarAtLeast(26, 1), "26.2 >= 26.1");
        assertTrue(McVersion.parse("27.1").isCalendarAtLeast(26, 1), "27.1 >= 26.1 (later year)");
        assertTrue(McVersion.parse("26.1.2").isCalendarAtLeast(26, 1), "26.1.2 >= 26.1");
        assertTrue(McVersion.parse("26.1-pre-3").isCalendarAtLeast(26, 1), "26.1-pre-3 >= 26.1");
        // A release version is never a calendar version.
        assertFalse(McVersion.parse("1.21.4").isCalendarAtLeast(26, 1), "1.21.4 is NOT a calendar version");
        assertFalse(McVersion.parse("1.22").isCalendarAtLeast(26, 1), "1.22 is NOT a calendar version");
        // UNKNOWN assumes newest, so it satisfies any calendar threshold.
        assertTrue(McVersion.parse("26w14a").isCalendarAtLeast(26, 1), "2026 weekly assumes newest");
        assertTrue(McVersion.parse("garbage").isCalendarAtLeast(99, 9), "junk assumes newest");

        // Pre-release tie-break: a pre-release sorts JUST BELOW its target patch, ordered by ordinal.
        assertTrue(McVersion.parse("26.1-pre-1").compareTo(McVersion.parse("26.1-pre-9")) < 0,
                "26.1-pre-1 < 26.1-pre-9");
        assertTrue(McVersion.parse("26.1-pre-9").compareTo(McVersion.parse("26.1")) < 0,
                "26.1-pre-9 < 26.1 (final release ranks above its pre-releases)");
        assertTrue(McVersion.parse("26.1-pre-1").compareTo(McVersion.parse("26.1")) < 0,
                "26.1-pre-1 < 26.1");
        assertTrue(McVersion.parse("26.1-rc-1").compareTo(McVersion.parse("26.1")) < 0,
                "26.1-rc-1 < 26.1");
        assertTrue(McVersion.parse("26.1-snapshot-3").compareTo(McVersion.parse("26.1")) < 0,
                "26.1-snapshot-3 < 26.1");
        // The ordinal alone separates same-patch pre-releases regardless of channel keyword.
        assertTrue(McVersion.parse("26.1-rc-1").compareTo(McVersion.parse("26.1-rc-2")) < 0,
                "26.1-rc-1 < 26.1-rc-2");
        // A pre-release of the next drop still outranks the current release.
        assertTrue(McVersion.parse("26.2-pre-1").compareTo(McVersion.parse("26.1")) > 0,
                "26.2-pre-1 > 26.1 (next drop is newer even as a pre-release)");
        // A pre-release sorts just below its own .patch target, above the prior patch.
        assertTrue(McVersion.parse("26.1.2-pre-3").compareTo(McVersion.parse("26.1.2")) < 0,
                "26.1.2-pre-3 < 26.1.2");
        assertTrue(McVersion.parse("26.1.2-pre-3").compareTo(McVersion.parse("26.1")) > 0,
                "26.1.2-pre-3 > 26.1 (targets the .2 patch)");

        // equals/hashCode reflect the pre-release ordinal but keep release-era ordering byte-stable.
        assertEquals(McVersion.parse("26.1-pre-1"), McVersion.parse("26.1-pre-1"),
                "equal calendar pre-releases");
        assertFalse(McVersion.parse("26.1-pre-1").equals(McVersion.parse("26.1-pre-2")),
                "26.1-pre-1 != 26.1-pre-2");
        assertFalse(McVersion.parse("26.1-pre-9").equals(McVersion.parse("26.1")),
                "a pre-release is not equal to its final release");
        assertTrue(McVersion.parse("26.1-pre-1").hashCode() == McVersion.parse("26.1-pre-1").hashCode(),
                "equal pre-releases hash equally");
        // Release-era equals/hashCode unchanged by the new ordinal field (all releases are FINAL).
        assertTrue(McVersion.parse("1.21.5").equals(McVersion.parse("1.21.5")), "1.21.5 == 1.21.5");
        assertFalse(McVersion.parse("1.21.4").equals(McVersion.parse("1.21.5")), "1.21.4 != 1.21.5");
        assertTrue(McVersion.parse("26.1").hashCode() == McVersion.parse("26.1").hashCode(),
                "26.1 (final) hashes stably");

        // parse stays TOTAL: pre/rc/snapshot/junk never throw and never return null.
        for (String odd : new String[] {"26.1-pre-1", "26.1-rc-9", "26.1-snapshot-3", "1.21.4-pre1",
                "24w44a", "", "  ", "..\\evil", "garbage", null}) {
            assertNotNull(McVersion.parse(odd), "parse never returns null: " + odd);
        }
    }
}
