package com.loontail.network.agent.minecraft.ui;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Offline coverage of the {@link Surface} render seam (W7-T01/ADR-0018): the composite draw ops
 * (panels, bevel boxes, clipped/centred text) and the clip/layer nesting are exercised against a
 * {@link FakeSurface} — no Minecraft, no reflection — asserting layout geometry, draw order, and
 * the {@link Rect} hit-test the overlay dispatches clicks through. {@link FakeSurface} implements
 * only the primitives, so this proves the whole toolkit funnels into them.
 */
final class CanvasLayoutTest {

    @Test
    void panelDrawsBorderThenInsetFill() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.panel(10, 20, 100, 40, 0xAA, 0xBB);

        List<FakeSurface.Op> rects = s.opsOf("rect");
        assertEquals(2, rects.size(), "a panel is a border frame plus an inset fill");
        // Border first (full bounds), fill second (inset by 1px on every side).
        assertEquals(new FakeSurface.Op("rect", 10, 20, 100, 40, 0xBB, null, 0), rects.get(0),
                "the border frame is drawn first at the full bounds");
        assertEquals(new FakeSurface.Op("rect", 11, 21, 98, 38, 0xAA, null, 0), rects.get(1),
                "the fill is inset by 1px on every side and drawn over the frame");
    }

    @Test
    void bevelBoxLayersFrameFaceHighlightShadowInOrder() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.bevelBox(0, 0, 50, 18, 0x01, 0x02, 0x03, 0x04);

        List<FakeSurface.Op> rects = s.opsOf("rect");
        assertEquals(4, rects.size(), "frame, face, top highlight, bottom shadow");
        assertEquals(0x02, rects.get(0).color(), "frame first");
        assertEquals(0x01, rects.get(1).color(), "face over the frame");
        assertEquals(0x03, rects.get(2).color(), "top 1px highlight");
        assertEquals(1, rects.get(2).height(), "the highlight is a 1px line");
        assertEquals(0x04, rects.get(3).color(), "bottom 1px shadow");
        assertEquals(16, rects.get(3).y(), "the shadow sits on the bottom inset row");
    }

    @Test
    void bevelBoxSkipsTheBevelWhenLightAndDarkAreZero() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.bevelBox(0, 0, 50, 18, 0x01, 0x02, 0, 0);
        assertEquals(2, s.opsOf("rect").size(), "a flat (disabled) box is just frame + face");
    }

    @Test
    void textCenteredOffsetsByHalfTheMeasuredWidth() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6); // 6px per char
        s.textCentered("abcd", 100, 50, 0xFF); // width = 24, half = 12

        List<FakeSurface.Op> texts = s.opsOf("text");
        assertEquals(1, texts.size());
        assertEquals(88, texts.get(0).x(), "centred text starts at centerX - width/2");
        assertEquals(50, texts.get(0).y());
        assertEquals("abcd", texts.get(0).text());
    }

    @Test
    void textClippedEllipsizesWhenItDoesNotFit() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6); // 6px/char; "..." = 18px
        // maxWidth 36 → limit 18 → at most 3 chars fit before the ellipsis.
        s.textClipped("abcdefgh", 0, 0, 36, 0xFF);

        assertEquals(List.of("abc..."), s.texts(), "clipped text is truncated with an ellipsis");
    }

    @Test
    void textClippedPassesShortTextThrough() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.textClipped("ab", 0, 0, 100, 0xFF);
        assertEquals(List.of("ab"), s.texts(), "text that fits is drawn verbatim");
    }

    @Test
    void clipAndLayerNestInPushPopOrder() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.pushLayer(400.0);
        s.pushClip(5, 5, 50, 50);
        s.rect(6, 6, 10, 10, 0x11);
        s.popClip();
        s.popLayer();

        List<String> order = s.ops.stream().map(FakeSurface.Op::kind).toList();
        assertEquals(List.of("layerPush", "clipPush", "rect", "clipPop", "layerPop"), order,
                "the draw is bracketed by the clip and layer push/pop in order");
    }

    @Test
    void hlineIsAOnePixelTallRect() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.hline(10, 30, 80, 0x22);
        assertEquals(new FakeSurface.Op("rect", 10, 30, 80, 1, 0x22, null, 0), s.opsOf("rect").get(0),
                "an hline is a 1px-tall filled rect");
    }

    @Test
    void zeroSizedRectIsDropped() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        s.rect(0, 0, 0, 10, 0x33);
        s.rect(0, 0, 10, 0, 0x33);
        s.rect(0, 0, -4, 10, 0x33);
        assertTrue(s.opsOf("rect").isEmpty(), "non-positive dimensions draw nothing");
    }

    @Test
    void screenMetricsAreReportedFromTheSurface() {
        FakeSurface s = new FakeSurface(427, 240, 6);
        assertEquals(427, s.width(), "width flows from the surface");
        assertEquals(240, s.height(), "height flows from the surface");
    }

    @Test
    void rectHitTestUsesHalfOpenBounds() {
        // The overlay dispatches clicks by Rect.contains; pin its half-open [x, x+w) semantics.
        Rect r = new Rect(10, 20, 30, 40); // covers x in [10,40), y in [20,60)
        assertTrue(r.contains(10, 20), "top-left corner is inside");
        assertTrue(r.contains(39, 59), "just inside the far edge");
        assertFalse(r.contains(40, 30), "the right edge is exclusive");
        assertFalse(r.contains(20, 60), "the bottom edge is exclusive");
        assertFalse(r.contains(9, 30), "left of the rect is outside");
    }
}
