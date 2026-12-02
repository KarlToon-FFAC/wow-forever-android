package com.winlator.widget;

/** A moving dead zone around the last accepted sample, following libinput's touchpad hysteresis. */
final class TouchMotionHysteresis {
    private final float radius;
    private float x, y;

    TouchMotionHysteresis(float density) {
        radius = 2f * density;
    }

    void reset(float x, float y) {
        this.x = x;
        this.y = y;
    }

    void update(float rawX, float rawY) {
        float dx = rawX - x;
        float dy = rawY - y;
        double distance = Math.hypot(dx, dy);
        if (distance <= radius) return;
        float fraction = (float) (1 - radius / distance);
        x += dx * fraction;
        y += dy * fraction;
    }

    float getX() { return x; }
    float getY() { return y; }
}
