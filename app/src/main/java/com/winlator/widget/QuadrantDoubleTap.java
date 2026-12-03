package com.winlator.widget;

/**
 * Pairs two completed taps in the same quadrant into a double tap. Single-tap quadrants never use
 * this, so they keep firing on lift with no added delay.
 */
final class QuadrantDoubleTap {
    /** Matches Android's double-tap timeout: first lift to second touch-down. */
    static final long WINDOW_MS = 300;
    /** Rejects accidental 'bounce' taps that come back faster than a finger can lift and return. */
    static final long MIN_GAP_MS = 30;

    private final float slop;
    private final boolean[] pending = new boolean[4];
    private final float[] pendingX = new float[4], pendingY = new float[4];
    private final long[] pendingUp = new long[4];

    QuadrantDoubleTap(float slop) { this.slop = slop; }

    /**
     * Records a valid tap (short, no drag) in {@code index}. Returns true when it completes a double
     * tap; the pair is consumed so a third tap starts over.
     */
    boolean onTap(int index, float x, float y, long downTime, long upTime) {
        if (index < 0 || index >= pending.length) return false;
        if (pending[index]) {
            long gap = downTime - pendingUp[index];
            boolean close = Math.hypot(x - pendingX[index], y - pendingY[index]) <= slop;
            if (gap >= MIN_GAP_MS && gap <= WINDOW_MS && close) {
                pending[index] = false;
                return true;
            }
        }
        pending[index] = true;
        pendingX[index] = x;
        pendingY[index] = y;
        pendingUp[index] = upTime;
        return false;
    }

    /** A drag, long press or cancel in the quadrant breaks any half-finished double tap. */
    void reset(int index) {
        if (index >= 0 && index < pending.length) pending[index] = false;
    }

    void clear() {
        java.util.Arrays.fill(pending, false);
    }

    boolean isPending(int index) { return index >= 0 && index < pending.length && pending[index]; }
}
