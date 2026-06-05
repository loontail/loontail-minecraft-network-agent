package com.loontail.network.agent.minecraft.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the incremental {@link Surface#ellipsize} (audit mc-ui-overlay#52) against {@link
 * FakeSurface}: it must be output-IDENTICAL to the prior measure-the-whole-prefix-each-step
 * implementation, and it must measure in a SINGLE forward pass (O(n) {@code textWidth} calls,
 * not the old O(n²) per-char String rebuild). Minecraft's font advances are additive, so a
 * per-char accumulation and a whole-prefix measurement agree; the proportional font here makes
 * that agreement a real (non-monospace) assertion.
 */
final class EllipsizeTest {

    /** A proportional font: 'i'/'l' are 2px, spaces 3px, everything else 6px (additive, no kerning). */
    private static int glyphWidth(String text) {
        int width = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            width += c == 'i' || c == 'l' ? 2 : c == ' ' ? 3 : 6;
        }
        return width;
    }

    /** The pre-fix reference: rebuild + measure the whole accumulated prefix each step (O(n²)). */
    private static String referenceEllipsize(FakeSurface s, String text, int maxWidth) throws Exception {
        if (text == null) {
            return "";
        }
        if (maxWidth <= 0 || s.textWidth(text) <= maxWidth) {
            return text;
        }
        int limit = maxWidth - s.textWidth(Surface.ELLIPSIS);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (s.textWidth(out.toString() + text.charAt(i)) > limit) {
                break;
            }
            out.append(text.charAt(i));
        }
        return out + Surface.ELLIPSIS;
    }

    @Test
    void incrementalOutputMatchesTheReferenceAcrossWidthsAndInputs() throws Exception {
        List<String> inputs = List.of(
                "", "a", "ill", "Notch", "a very long friend name that overflows",
                "iiiilllliiii", "MixedWidth_Name 123", "WWWWWWWWWWWW", "   spaced   out   ");
        for (String input : inputs) {
            for (int maxWidth = 0; maxWidth <= 120; maxWidth += 3) {
                FakeSurface incremental = new FakeSurface(320, 240, EllipsizeTest::glyphWidth);
                FakeSurface reference = new FakeSurface(320, 240, EllipsizeTest::glyphWidth);
                String got = incremental.ellipsize(input, maxWidth);
                String want = referenceEllipsize(reference, input, maxWidth);
                assertEquals(want, got,
                        "ellipsize(\"" + input + "\", " + maxWidth + ") must match the reference");
            }
        }
    }

    @Test
    void measuresInASinglePass() throws Exception {
        // A long string truncated near its end, so the per-char loop runs a long way and the
        // O(n²) rebuild's growing-prefix cost is large.
        String input = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"; // 52 chars, 6px each
        FakeSurface incremental = new FakeSurface(320, 240, 6);
        FakeSurface reference = new FakeSurface(320, 240, 6);

        String got = incremental.ellipsize(input, 300); // limit = 300 - 18 = 282 → 47 chars + "..."
        String want = referenceEllipsize(reference, input, 300);
        assertEquals(want, got, "single-pass output matches the reference");
        assertEquals("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTU...", got);

        // The discriminator is the TOTAL text measured, not the call count (both call textWidth
        // once per step). The incremental pass measures the whole string once + the ellipsis +
        // ONE char per step (≈ 2n). The O(n²) reference re-measures a growing prefix each step
        // (≈ n²/2). Assert the incremental cost is linear AND strictly below the reference's.
        assertTrue(incremental.textWidthCharsMeasured <= 3 * input.length() + 3,
                "incremental ellipsize measures a linear amount of text, got "
                        + incremental.textWidthCharsMeasured);
        assertTrue(incremental.textWidthCharsMeasured < reference.textWidthCharsMeasured,
                "incremental (" + incremental.textWidthCharsMeasured + ") measures strictly less "
                        + "text than the O(n²) reference (" + reference.textWidthCharsMeasured + ")");
    }

    @Test
    void shortTextIsReturnedVerbatimWithoutScanning() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        String result = s.ellipsize("ok", 100);
        assertEquals("ok", result, "text that already fits is returned unchanged");
        assertEquals(1, s.textWidthCalls, "only the single whole-string fit check is measured");
    }

    @Test
    void nullAndNonPositiveWidthAreHandled() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        assertEquals("", s.ellipsize(null, 50), "null text ellipsizes to empty");
        assertEquals("keep", s.ellipsize("keep", 0), "a non-positive maxWidth returns the text as-is");
    }
}
