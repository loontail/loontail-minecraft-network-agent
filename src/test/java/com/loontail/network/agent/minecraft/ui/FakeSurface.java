package com.loontail.network.agent.minecraft.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.ToIntFunction;

/**
 * An in-memory {@link Surface} for offline UI tests: it records every primitive draw op in
 * call order and measures text with a deterministic, injectable font model, so layout,
 * hit-testing and draw-order can be asserted with no Minecraft and no reflection. Only the
 * primitives are implemented; the panels/bevels/clipped-and-centred text and the ellipsize
 * exercised through {@link Surface}'s default methods all funnel down into these records.
 *
 * <p>{@code textWidth} also records how many times it was called and the total length of text
 * it measured, so a single-pass measurement algorithm (the incremental ellipsize, which measures
 * one char per step) is distinguishable from the O(n²) rebuild (which re-measures a growing prefix).
 */
final class FakeSurface implements Surface {

    /** A recorded primitive op; {@code kind} is {@code rect}/{@code text}/{@code clipPush}/… . */
    record Op(String kind, int x, int y, int width, int height, int color, String text, double z) {
    }

    private final int width;
    private final int height;
    private final ToIntFunction<String> font;
    final List<Op> ops = new ArrayList<>();
    int textWidthCalls;
    int textWidthCharsMeasured;

    /** A surface of {@code w×h} measuring every char as {@code charWidth} pixels. */
    FakeSurface(int width, int height, int charWidth) {
        this(width, height, text -> text == null ? 0 : text.length() * charWidth);
    }

    FakeSurface(int width, int height, ToIntFunction<String> font) {
        this.width = width;
        this.height = height;
        this.font = font;
    }

    @Override
    public int width() {
        return width;
    }

    @Override
    public int height() {
        return height;
    }

    @Override
    public void rect(int x, int y, int width, int height, int color) {
        if (width <= 0 || height <= 0) {
            return;
        }
        ops.add(new Op("rect", x, y, width, height, color, null, 0));
    }

    @Override
    public int textWidth(String text) {
        textWidthCalls++;
        if (text != null) {
            textWidthCharsMeasured += text.length();
        }
        return font.applyAsInt(text);
    }

    @Override
    public void text(String text, int x, int y, int color) {
        ops.add(new Op("text", x, y, 0, 0, color, text == null ? "" : text, 0));
    }

    @Override
    public void pushClip(int x, int y, int width, int height) {
        ops.add(new Op("clipPush", x, y, width, height, 0, null, 0));
    }

    @Override
    public void popClip() {
        ops.add(new Op("clipPop", 0, 0, 0, 0, 0, null, 0));
    }

    @Override
    public void pushLayer(double z) {
        ops.add(new Op("layerPush", 0, 0, 0, 0, 0, null, z));
    }

    @Override
    public void popLayer() {
        ops.add(new Op("layerPop", 0, 0, 0, 0, 0, null, 0));
    }

    @Override
    public void avatar(UUID uuid, String name, int x, int y, int size) {
        ops.add(new Op("avatar", x, y, size, size, 0, name, 0));
    }

    @Override
    public void selfAvatar(int x, int y, int size) {
        ops.add(new Op("selfAvatar", x, y, size, size, 0, null, 0));
    }

    @Override
    public void blitIcon(Object location, int x, int y, int size, int textureSize, int color) {
        ops.add(new Op("icon", x, y, size, size, color, null, 0));
    }

    // --- Assertion helpers -------------------------------------------------

    List<Op> opsOf(String kind) {
        return ops.stream().filter(op -> op.kind().equals(kind)).toList();
    }

    List<String> texts() {
        return ops.stream().filter(op -> op.kind().equals("text")).map(Op::text).toList();
    }
}
