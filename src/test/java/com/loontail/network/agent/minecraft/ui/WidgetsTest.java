package com.loontail.network.agent.minecraft.ui;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Offline coverage of the stateless {@link Widgets} kit (W7-T03/ADR-0018): each widget is drawn
 * against a {@link FakeSurface} and its clickable {@link Rect} captured through the hotspot sink,
 * so hit-testing — which bounds register, whether they are enabled, and which {@link Runnable}
 * they carry — is asserted with no Minecraft and no reflection. {@code Icons} is only touched by
 * {@code iconButton}'s "✕" texture path, so it is {@code null} here and the icon button is exercised
 * through its (icon-free) glyph-text path.
 */
final class WidgetsTest {

    private record Hit(Rect bounds, boolean enabled, Runnable onClick) {
    }

    /** A recording hotspot sink standing in for the controller's hotspot list. */
    private static final class RecordingHotspots implements Widgets.Hotspots {
        final List<Hit> hits = new ArrayList<>();

        @Override
        public void add(Rect bounds, boolean enabled, Runnable onClick) {
            hits.add(new Hit(bounds, enabled, onClick));
        }
    }

    private static Widgets widgets(FakeSurface surface, int pointerX, int pointerY,
                                   RecordingHotspots hotspots, Widgets.Scroll scroll) {
        return new Widgets(surface, pointerX, pointerY, hotspots, null, scroll);
    }

    @Test
    void enabledButtonRegistersItsBoundsAsAClickHotspot() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());
        Rect rect = new Rect(10, 20, 60, 18);
        Runnable action = () -> {
        };

        w.button(rect, "OK", true, true, action);

        assertEquals(1, hotspots.hits.size(), "an enabled button registers one hotspot");
        Hit hit = hotspots.hits.get(0);
        assertEquals(rect, hit.bounds(), "the hotspot covers the button's bounds");
        assertTrue(hit.enabled(), "the hotspot is enabled");
        assertSame(action, hit.onClick(), "the hotspot carries the button's click action");
    }

    @Test
    void disabledButtonRegistersNoHotspotButStillDraws() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());

        w.button(new Rect(0, 0, 60, 18), "No", false, false, () -> {
        });

        assertTrue(hotspots.hits.isEmpty(), "a disabled button is not clickable");
        assertFalse(s.opsOf("rect").isEmpty(), "a disabled button still draws its frame + face");
    }

    @Test
    void buttonWithNullActionDrawsButRegistersNoHotspot() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());

        w.button(new Rect(0, 0, 60, 18), "Added", false, true, null);

        assertTrue(hotspots.hits.isEmpty(), "an enabled-but-actionless button registers no hotspot");
    }

    @Test
    void hoveredButtonUsesABrighterFaceThanWhenNotHovered() throws Exception {
        Rect rect = new Rect(10, 10, 60, 18);
        // Pointer inside the rect → hovered; the face (second rect drawn) is the hover shade.
        FakeSurface hovered = new FakeSurface(320, 240, 6);
        widgets(hovered, 40, 19, new RecordingHotspots(), new Widgets.Scroll())
                .button(rect, "Go", false, true, () -> {
                });
        FakeSurface notHovered = new FakeSurface(320, 240, 6);
        widgets(notHovered, 200, 200, new RecordingHotspots(), new Widgets.Scroll())
                .button(rect, "Go", false, true, () -> {
                });

        int hoverFace = hovered.opsOf("rect").get(1).color();
        int restFace = notHovered.opsOf("rect").get(1).color();
        assertEquals(Theme.BTN_HOVER, hoverFace, "a hovered secondary button uses the hover face");
        assertEquals(Theme.BTN, restFace, "an un-hovered secondary button uses the base face");
    }

    @Test
    void iconButtonGlyphPathRegistersAHotspotAndDrawsTheGlyph() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());
        Rect rect = new Rect(5, 5, 18, 18);
        Runnable action = () -> {
        };

        w.iconButton(rect, "+", true, action);

        assertEquals(List.of("+"), s.texts(), "the glyph is drawn centred");
        assertEquals(1, hotspots.hits.size());
        assertSame(action, hotspots.hits.get(0).onClick(), "the icon button carries its action");
    }

    @Test
    void disabledIconButtonRegistersNoHotspot() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());

        w.iconButton(new Rect(0, 0, 18, 18), "+", false, () -> {
        });

        assertTrue(hotspots.hits.isEmpty(), "a disabled icon button is not clickable");
    }

    @Test
    void toggleSwitchAlwaysRegistersTheWholeRowAsAHotspot() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());
        Rect row = new Rect(0, 0, 200, 20);
        Runnable toggle = () -> {
        };

        w.toggleSwitch(row, "Free join", true, toggle);

        assertEquals(1, hotspots.hits.size(), "a toggle row is always clickable (on or off)");
        assertEquals(row, hotspots.hits.get(0).bounds(), "the whole row is the hit target");
        assertSame(toggle, hotspots.hits.get(0).onClick());
    }

    @Test
    void searchFieldRegistersAHotspotThatRunsOnFocus() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        RecordingHotspots hotspots = new RecordingHotspots();
        Widgets w = widgets(s, 0, 0, hotspots, new Widgets.Scroll());
        Rect rect = new Rect(0, 0, 120, 16);
        boolean[] focused = {false};

        w.searchField(rect, "", false, () -> focused[0] = true);

        assertEquals(1, hotspots.hits.size(), "the field is a single clickable hotspot");
        hotspots.hits.get(0).onClick().run();
        assertTrue(focused[0], "clicking the field runs the focus callback");
    }

    @Test
    void focusedSearchFieldDrawsACaretAfterTheText() throws Exception {
        FakeSurface s = new FakeSurface(320, 240, 6);
        widgets(s, 0, 0, new RecordingHotspots(), new Widgets.Scroll())
                .searchField(new Rect(0, 0, 120, 16), "ab", true, () -> {
                });

        assertEquals(List.of("ab"), s.texts(), "the focused field draws the query text (no placeholder)");
        // text(2 chars @6px=12) at x=6 → caret is a 1px-wide rect just past it.
        boolean caret = s.opsOf("rect").stream().anyMatch(op -> op.width() == 1 && op.height() == 10);
        assertTrue(caret, "a 1px caret is drawn after the focused text");
    }

    @Test
    void scrollbarIsDrawnOnlyWhenContentOverflows() throws Exception {
        Rect view = new Rect(0, 0, 100, 50);
        Widgets.Scroll scroll = new Widgets.Scroll();

        FakeSurface fits = new FakeSurface(320, 240, 6);
        widgets(fits, 0, 0, new RecordingHotspots(), scroll).scrollbar(view, 40);
        assertTrue(fits.opsOf("rect").isEmpty(), "no scrollbar when the content fits the view");

        FakeSurface overflows = new FakeSurface(320, 240, 6);
        scroll.setContentHeight(200, 50);
        widgets(overflows, 0, 0, new RecordingHotspots(), scroll).scrollbar(view, 200);
        assertEquals(1, overflows.opsOf("rect").size(), "an overflowing list draws a scrollbar thumb");
    }

    @Test
    void scrollStateClampsToTheContentRange() {
        Widgets.Scroll scroll = new Widgets.Scroll();
        scroll.setContentHeight(200, 50); // maxScroll = 150
        assertEquals(150, scroll.maxScroll());

        scroll.scrollBy(-1000); // scroll past the bottom
        assertEquals(150, scroll.scroll(), "scroll is clamped to maxScroll");
        scroll.scrollBy(1000); // scroll past the top
        assertEquals(0, scroll.scroll(), "scroll is clamped to zero");

        scroll.reset();
        assertEquals(0, scroll.scroll(), "reset returns to the top");
        assertEquals(0, scroll.maxScroll(), "reset clears the range");
    }

    @Test
    void hoverUsesTheFramePointerAndHalfOpenBounds() {
        Widgets w = widgets(new FakeSurface(320, 240, 6), 39, 59, new RecordingHotspots(),
                new Widgets.Scroll());
        assertTrue(w.hover(new Rect(10, 20, 30, 40)), "the pointer just inside the far edge hovers");
        assertFalse(w.hover(new Rect(40, 60, 10, 10)), "the pointer on the exclusive edge does not hover");
        assertEquals(39, w.pointerX());
        assertEquals(59, w.pointerY());
    }
}
