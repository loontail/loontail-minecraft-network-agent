package com.loontail.network.agent.minecraft.ui;

/** An axis-aligned rectangle in GUI space, used for layout and hit-testing. */
record Rect(int x, int y, int width, int height) {

    boolean contains(double pointX, double pointY) {
        return pointX >= x && pointX < x + width && pointY >= y && pointY < y + height;
    }

    int right() {
        return x + width;
    }

    int bottom() {
        return y + height;
    }

    int centerX() {
        return x + width / 2;
    }

    int centerY() {
        return y + height / 2;
    }
}
