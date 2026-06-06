package com.loontail.network.core.compat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.loontail.network.core.compat.Compatibility.Reason;
import com.loontail.network.core.model.Loader;
import org.junit.jupiter.api.Test;

/**
 * The join-compatibility rule: identical version AND identical loader is the only compatible
 * pairing; an unknown loader on either side blocks (and outranks a version mismatch, since nothing
 * can be verified). Versions compare case-insensitively/trimmed; an absent version blocks.
 */
class CompatibilityTest {

    @Test
    void sameVersionAndLoaderIsCompatible() {
        Compatibility.Verdict verdict = Compatibility.check("1.21.4", Loader.FABRIC, "1.21.4", Loader.FABRIC);
        assertTrue(verdict.compatible());
        assertEquals(Reason.COMPATIBLE, verdict.reason());
        assertTrue(Compatibility.check("1.21.4", Loader.VANILLA, "1.21.4", Loader.VANILLA).compatible(),
                "vanilla matches vanilla");
    }

    @Test
    void differentVersionIsBlocked() {
        Compatibility.Verdict verdict = Compatibility.check("1.21.4", Loader.FABRIC, "1.21.5", Loader.FABRIC);
        assertFalse(verdict.compatible());
        assertEquals(Reason.VERSION_MISMATCH, verdict.reason());
    }

    @Test
    void differentLoaderIsBlocked() {
        Compatibility.Verdict verdict = Compatibility.check("1.21.4", Loader.FABRIC, "1.21.4", Loader.FORGE);
        assertFalse(verdict.compatible());
        assertEquals(Reason.LOADER_MISMATCH, verdict.reason());
    }

    @Test
    void unknownLoaderOnEitherSideIsBlocked() {
        assertEquals(Reason.UNKNOWN_LOADER,
                Compatibility.check("1.21.4", Loader.UNKNOWN, "1.21.4", Loader.FABRIC).reason());
        assertEquals(Reason.UNKNOWN_LOADER,
                Compatibility.check("1.21.4", Loader.FABRIC, "1.21.4", Loader.UNKNOWN).reason());
        assertEquals(Reason.UNKNOWN_LOADER,
                Compatibility.check("1.21.4", Loader.FABRIC, "1.21.4", null).reason(),
                "a null (unreported) loader is treated as UNKNOWN");
    }

    @Test
    void unknownLoaderOutranksAVersionMismatch() {
        assertEquals(Reason.UNKNOWN_LOADER,
                Compatibility.check("1.21.4", Loader.FABRIC, "1.21.5", Loader.UNKNOWN).reason(),
                "when nothing can be verified, UNKNOWN_LOADER is the reported reason");
    }

    @Test
    void absentVersionIsBlockedAsVersionMismatch() {
        assertEquals(Reason.VERSION_MISMATCH,
                Compatibility.check(null, Loader.FABRIC, "1.21.4", Loader.FABRIC).reason());
        assertEquals(Reason.VERSION_MISMATCH,
                Compatibility.check("1.21.4", Loader.FABRIC, null, Loader.FABRIC).reason());
        assertEquals(Reason.VERSION_MISMATCH,
                Compatibility.check("", Loader.FABRIC, "", Loader.FABRIC).reason(),
                "two empty versions don't count as a match");
    }

    @Test
    void versionComparisonIsCaseInsensitiveAndTrimmed() {
        assertTrue(Compatibility.check("1.21.4", Loader.FABRIC, " 1.21.4 ", Loader.FABRIC).compatible());
        assertTrue(Compatibility.check("24W44A", Loader.FABRIC, "24w44a", Loader.FABRIC).compatible());
    }
}
