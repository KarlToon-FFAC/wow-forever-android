package com.winlator.widget;

/** Landscape shooter hit testing: lower-left / lower-right corner sectors. */
final class LandscapeShooterCorners {
    private LandscapeShooterCorners() {}

    /**
     * @param radiusFraction fraction of the short side (typically 0.15..1)
     * @param left true for lower-left corner, false for lower-right
     */
    static boolean contains(float x, float y, int width, int height, boolean left, float radiusFraction) {
        if (width <= 0 || height <= 0) return false;
        float radius = Math.min(width, height) * radiusFraction;
        float cx = left ? 0f : width;
        float cy = height;
        return Math.hypot(x - cx, y - cy) <= radius;
    }
}
