package com.loontail.network.agent.minecraft.version;

import com.loontail.network.agent.test.Assert;

/** Version parsing, ordering and the forward-compatible "newest" fallback. */
public final class McVersionTest {

    public static void run() {
        // Plain release.patch.
        McVersion current = McVersion.parse("1.21.4");
        Assert.isTrue(current.isRecognised(), "1.21.4 is recognised");
        Assert.isTrue(current.isAtLeast(20, 2), "1.21.4 >= 1.20.2");
        Assert.isTrue(current.isAtLeast(21, 4), "1.21.4 >= 1.21.4");
        Assert.isFalse(current.isAtLeast(21, 5), "1.21.4 is NOT >= 1.21.5");
        Assert.isFalse(current.isAtLeast(22, 0), "1.21.4 is NOT >= 1.22");

        // release with no patch == .0
        McVersion noPatch = McVersion.parse("1.21");
        Assert.isTrue(noPatch.isAtLeast(21, 0), "1.21 >= 1.21.0");
        Assert.isFalse(noPatch.isAtLeast(21, 1), "1.21 is NOT >= 1.21.1");

        // Boundary of the modern profile.
        Assert.isTrue(McVersion.parse("1.20.2").isAtLeast(20, 2), "1.20.2 is the boundary");
        Assert.isFalse(McVersion.parse("1.20.1").isAtLeast(20, 2), "1.20.1 below boundary");
        Assert.isFalse(McVersion.parse("1.19.4").isAtLeast(20, 2), "1.19.4 below boundary");

        // Snapshots / pre-releases / junk / null => "newest" (claimed by the open-ended profile).
        for (String odd : new String[] {"24w44a", "1.21.4-pre1", "1.21.4-rc1", "", "garbage", null}) {
            McVersion newest = McVersion.parse(odd);
            Assert.isFalse(newest.isRecognised(), "not recognised: " + odd);
            Assert.isTrue(newest.isAtLeast(20, 2), "newest >= modern boundary: " + odd);
            Assert.isTrue(newest.isAtLeast(999, 999), "newest compares as max: " + odd);
        }

        // Future releases are >= the modern boundary (forward-compatible).
        Assert.isTrue(McVersion.parse("1.22").isAtLeast(20, 2), "future 1.22 >= modern");
        Assert.isTrue(McVersion.parse("1.30.7").isAtLeast(20, 2), "future 1.30.7 >= modern");

        // Calendar versions (2026+ scheme): a distinct, recognised, deobfuscated family.
        McVersion calendar = McVersion.parse("26.1");
        Assert.isTrue(calendar.isRecognised(), "26.1 is recognised");
        Assert.isTrue(calendar.isDeobfuscatedRuntime(), "26.1 is the deobfuscated era");
        Assert.isTrue(calendar.isAtLeast(20, 2), "26.1 is claimed by the modern profile (>= 1.20.2)");
        Assert.isTrue(McVersion.parse("26.1.2").isDeobfuscatedRuntime(), "26.1.2 is deobfuscated");
        Assert.isTrue(McVersion.parse("26.2-pre-3").isDeobfuscatedRuntime(),
                "calendar pre-release is deobfuscated");
        Assert.isFalse(McVersion.parse("1.21.11").isDeobfuscatedRuntime(), "1.21.11 is still obfuscated");
        Assert.isTrue(McVersion.parse("26w14a").isDeobfuscatedRuntime(), "2026 weekly snapshot is deobfuscated");
        Assert.isFalse(McVersion.parse("24w44a").isDeobfuscatedRuntime(), "2024 weekly snapshot is obfuscated");

        // Ordering.
        Assert.isTrue(McVersion.parse("1.21.4").compareTo(McVersion.parse("1.21.5")) < 0, "1.21.4 < 1.21.5");
        Assert.isTrue(McVersion.parse("1.22").compareTo(McVersion.parse("1.21.9")) > 0, "1.22 > 1.21.9");
        Assert.isTrue(McVersion.parse("1.21").compareTo(McVersion.parse("1.21.0")) == 0, "1.21 == 1.21.0");
        // Calendar sorts after every 1.x (a releaseTime proxy, not lexical).
        Assert.isTrue(McVersion.parse("1.21.11").compareTo(McVersion.parse("26.1")) < 0, "1.21.11 < 26.1");
        Assert.isTrue(McVersion.parse("26.1").compareTo(McVersion.parse("26.1.2")) < 0, "26.1 < 26.1.2");
        Assert.isTrue(McVersion.parse("26.1").compareTo(McVersion.parse("1.40.0")) > 0,
                "26.1 > 1.40.0 (calendar is newer than any 1.x)");
        Assert.equals(McVersion.parse("1.21.4"), McVersion.parse("1.21.4"), "equal versions");
        Assert.isTrue(McVersion.parse("1.21.4").hashCode() == McVersion.parse("1.21.4").hashCode(),
                "equal versions hash equally");
    }
}
