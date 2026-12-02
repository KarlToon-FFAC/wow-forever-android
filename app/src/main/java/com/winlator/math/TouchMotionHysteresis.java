package com.winlator.math;

/** A moving dead zone around the last accepted sample, following libinput's touchpad hysteresis. */
public final class TouchMotionHysteresis {
    private final float radius;
    private float x, y;

    public TouchMotionHysteresis(float density) {
        radius = 2f * density;
    }

    public void reset(float x, float y) {
        this.x = x;
        this.y = y;
    }

    public void update(float rawX, float rawY) {
        float dx = rawX - x;
        float dy = rawY - y;
        double distance = Math.hypot(dx, dy);
        if (distance <= radius) return;
        float fraction = (float) (1 - radius / distance);
        x += dx * fraction;
        y += dy * fraction;
    }

    public float getX() { return x; }
    public float getY() { return y; }
}
