package com.winlator.widget;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import java.util.List;

/** Finds two equal edge-to-edge gaps along one axis while a layout control is being dragged. */
final class EqualSpacingSnap {
    private final boolean horizontal;
    boolean active;
    int center;
    int gapStart1, gapEnd1, gapStart2, gapEnd2;
    private int bandStart, bandEnd;
    private float bestDistance;
    private boolean hadSnap;
    private int previousCenter;

    EqualSpacingSnap(boolean horizontal) { this.horizontal = horizontal; }

    void clear() { active = false; }

    boolean find(float x, float y, Rect moving, Rect area, List<Rect> peers,
                 float capture, float alignmentDistance) {
        hadSnap = active;
        previousCenter = center;
        active = false;
        bestDistance = Float.POSITIVE_INFINITY;
        if (peers.size() < 2) return false;

        float raw = horizontal ? x : y;
        float cross = horizontal ? y : x;
        int size = end(moving) - start(moving);
        int crossSize = crossEnd(moving) - crossStart(moving);
        if (size <= 0 || crossSize <= 0) return false;
        // All three controls must intersect the same row or column. Sample both sides of
        // the center so a row can also contain controls with different heights or widths.
        scanLane(raw, cross, size, area, peers, capture, alignmentDistance);
        if (crossSize >= 4) {
            scanLane(raw, cross - crossSize * .25f, size, area, peers, capture, alignmentDistance);
            scanLane(raw, cross + crossSize * .25f, size, area, peers, capture, alignmentDistance);
        }
        return active;
    }

    private void scanLane(float raw, float lane, int size, Rect area, List<Rect> peers,
                          float capture, float alignmentDistance) {
        if (lane < crossStart(area) || lane >= crossEnd(area)) return;
        Rect left = null, left2 = null, right = null, right2 = null;
        for (int i = 0; i < peers.size(); i++) {
            Rect r = peers.get(i);
            if (lane < crossStart(r) || lane >= crossEnd(r)) continue;
            if (end(r) <= raw) {
                if (left == null || end(r) > end(left)) {
                    left2 = left;
                    left = r;
                } else if (left2 == null || end(r) > end(left2)) left2 = r;
            } else if (start(r) >= raw) {
                if (right == null || start(r) < start(right)) {
                    right2 = right;
                    right = r;
                } else if (right2 == null || start(r) < start(right2)) right2 = r;
            } else {
                return; // A control occupies this lane at the proposed center.
            }
        }

        int low = left == null ? start(area) : Math.max(start(area), end(left));
        int high = right == null ? end(area) : Math.min(end(area), start(right));
        if (high - low < size) return;
        if (left != null && right != null) {
            int free = start(right) - end(left) - size;
            int movingStart = end(left) + (free + 1) / 2;
            if (free >= 2 && movingStart >= low && movingStart + size <= high)
                offer(raw, movingStart + size/2, capture, alignmentDistance,
                        left, right, end(left), movingStart, movingStart + size, start(right));
        }
        if (left2 != null) {
            int gap = start(left) - end(left2);
            int movingStart = end(left) + gap;
            if (gap > 0 && movingStart >= low && movingStart + size <= high)
                offer(raw, movingStart + size/2, capture, alignmentDistance,
                        left2, left, end(left2), start(left), end(left), movingStart);
        }
        if (right2 != null) {
            int gap = start(right2) - end(right);
            int movingEnd = start(right) - gap;
            if (gap > 0 && movingEnd - size >= low && movingEnd <= high)
                offer(raw, movingEnd - size + size/2, capture, alignmentDistance,
                        right, right2, movingEnd, start(right), end(right), start(right2));
        }
    }

    private void offer(float raw, int candidate, float capture, float alignmentDistance,
                       Rect a, Rect b, int from1, int to1, int from2, int to2) {
        float distance = Math.abs(raw - candidate);
        float radius = hadSnap && candidate == previousCenter ? capture * 1.5f : capture;
        if (distance > radius || distance > alignmentDistance || distance >= bestDistance) return;
        bestDistance = distance;
        center = candidate;
        gapStart1 = from1;
        gapEnd1 = to1;
        gapStart2 = from2;
        gapEnd2 = to2;
        bandStart = Math.max(crossStart(a), crossStart(b));
        bandEnd = Math.min(crossEnd(a), crossEnd(b));
        active = true;
    }

    void draw(Canvas canvas, Paint paint, Rect moving, float tick) {
        if (!active) return;
        int lo = Math.max(bandStart, crossStart(moving));
        int hi = Math.min(bandEnd, crossEnd(moving));
        if (hi <= lo) return;
        float lane = (lo + hi) / 2f;
        drawGap(canvas, paint, gapStart1, gapEnd1, lane, tick);
        drawGap(canvas, paint, gapStart2, gapEnd2, lane, tick);
    }

    private void drawGap(Canvas canvas, Paint paint, int start, int end, float lane, float tick) {
        if (horizontal) {
            canvas.drawLine(start, lane, end, lane, paint);
            canvas.drawLine(start, lane-tick, start, lane+tick, paint);
            canvas.drawLine(end, lane-tick, end, lane+tick, paint);
        } else {
            canvas.drawLine(lane, start, lane, end, paint);
            canvas.drawLine(lane-tick, start, lane+tick, start, paint);
            canvas.drawLine(lane-tick, end, lane+tick, end, paint);
        }
    }

    private int start(Rect r) { return horizontal ? r.left : r.top; }
    private int end(Rect r) { return horizontal ? r.right : r.bottom; }
    private int crossStart(Rect r) { return horizontal ? r.top : r.left; }
    private int crossEnd(Rect r) { return horizontal ? r.bottom : r.right; }
}
