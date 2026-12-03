package com.winlator.widget;

/**
 * Pairs two completed taps in the same quadrant into a double tap. Single-tap quadrants never use
 * this, so they keep firing on lift with no added delay.
 *
 * <p>Both taps must already be clean (short, little movement, one finger). This class only enforces
 * the gap from the first lift to the second touch-down and the distance between the two contact
 * points; {@link ShooterQuadrantInput} applies the per-tap duration and movement limits.
 */
final class QuadrantDoubleTap {
    /** First lift to second touch-down. Tight enough that a casual second poke does not count. */
    static final long WINDOW_MS = 210;
    /** Rejects accidental 'bounce' taps that come back faster than a finger can lift and return. */
    static final long MIN_GAP_MS = 30;
    /** Each individual tap (down to up). A slow press or hold is not a tap. */
    static final long TAP_MAX_MS = 170;
    /** Maximum distance between the two contact points, in dp. */
    static final float SLOP_DP = 32f;
    /** Maximum movement during each individual tap, in dp. Tighter than a thumb-stick tap. */
    static final float MOVE_SLOP_DP = 8f;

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
