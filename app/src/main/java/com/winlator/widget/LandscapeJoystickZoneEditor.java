package com.winlator.widget;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;

import app.gamenative.data.LandscapeJoystickRect;
import app.gamenative.data.ShooterModeConfig;

/**
 * On-canvas editor for landscape shooter joystick recognition rectangles.
 * Drag the body to move; drag edges/corners to resize width and height independently.
 */
final class LandscapeJoystickZoneEditor {
    enum Side { NONE, LEFT, RIGHT }
    private enum Handle { NONE, MOVE, N, S, E, W, NE, NW, SE, SW }

    private final RectF leftRect = new RectF();
    private final RectF rightRect = new RectF();
    /** Config used to seed the rectangles; kept so a start before layout can be resolved once sized. */
    private ShooterModeConfig sourceConfig;
    private boolean laidOut = false;
    private Side selected = Side.NONE;
    private Handle activeHandle = Handle.NONE;
    private float grabX;
    private float grabY;
    private final RectF startRect = new RectF();
    private float handleHitSlop = 28f;
    private float handleDrawSize = 14f;

    void setDensity(float density) {
        handleHitSlop = 28f * density;
        handleDrawSize = 14f * density;
    }

    void begin(ShooterModeConfig config, int width, int height) {
        sourceConfig = config;
        laidOut = false;
        selected = Side.NONE;
        activeHandle = Handle.NONE;
        ensureLaidOut(width, height);
    }

    /** Resolve the rectangles once the view has a real size (it may be GONE / unlaid when editing starts). */
    void ensureLaidOut(int width, int height) {
        if (laidOut || width <= 0 || height <= 0) return;
        leftRect.set(LandscapeShooterCorners.resolve(width, height, true, sourceConfig));
        rightRect.set(LandscapeShooterCorners.resolve(width, height, false, sourceConfig));
        laidOut = true;
    }

    boolean isLaidOut() {
        return laidOut;
    }

    void cancel() {
        selected = Side.NONE;
        activeHandle = Handle.NONE;
        sourceConfig = null;
        laidOut = false;
    }

    LandscapeJoystickRect leftFractions(int width, int height) {
        return LandscapeShooterCorners.toFractions(leftRect, width, height);
    }

    LandscapeJoystickRect rightFractions(int width, int height) {
        return LandscapeShooterCorners.toFractions(rightRect, width, height);
    }

    Side getSelected() {
        return selected;
    }

    boolean onTouch(MotionEvent event, int width, int height) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                return onDown(x, y);
            case MotionEvent.ACTION_MOVE:
                if (selected == Side.NONE || activeHandle == Handle.NONE) return true;
                applyDrag(x, y, width, height);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activeHandle = Handle.NONE;
                return true;
            default:
                return true;
        }
    }

    private boolean onDown(float x, float y) {
        Side hit = hitSide(x, y);
        if (hit == Side.NONE) {
            selected = Side.NONE;
            activeHandle = Handle.NONE;
            return true;
        }
        selected = hit;
        RectF rect = rectFor(selected);
        activeHandle = hitHandle(rect, x, y);
        if (activeHandle == Handle.NONE) activeHandle = Handle.MOVE;
        grabX = x;
        grabY = y;
        startRect.set(rect);
        return true;
    }

    private Side hitSide(float x, float y) {
        // Prefer the already-selected rect when both contain the point.
        if (selected == Side.LEFT && inflateContains(leftRect, x, y)) return Side.LEFT;
        if (selected == Side.RIGHT && inflateContains(rightRect, x, y)) return Side.RIGHT;
        boolean inLeft = inflateContains(leftRect, x, y);
        boolean inRight = inflateContains(rightRect, x, y);
        if (inLeft && !inRight) return Side.LEFT;
        if (inRight && !inLeft) return Side.RIGHT;
        if (inLeft) {
            float dl = dist2(x, y, leftRect.centerX(), leftRect.centerY());
            float dr = dist2(x, y, rightRect.centerX(), rightRect.centerY());
            return dl <= dr ? Side.LEFT : Side.RIGHT;
        }
        return Side.NONE;
    }

    private boolean inflateContains(RectF rect, float x, float y) {
        RectF hit = new RectF(rect);
        hit.inset(-handleHitSlop * 0.35f, -handleHitSlop * 0.35f);
        return hit.contains(x, y);
    }

    private Handle hitHandle(RectF rect, float x, float y) {
        boolean nearL = Math.abs(x - rect.left) <= handleHitSlop;
        boolean nearR = Math.abs(x - rect.right) <= handleHitSlop;
        boolean nearT = Math.abs(y - rect.top) <= handleHitSlop;
        boolean nearB = Math.abs(y - rect.bottom) <= handleHitSlop;
        boolean insideX = x >= rect.left - handleHitSlop && x <= rect.right + handleHitSlop;
        boolean insideY = y >= rect.top - handleHitSlop && y <= rect.bottom + handleHitSlop;
        if (nearT && nearL) return Handle.NW;
        if (nearT && nearR) return Handle.NE;
        if (nearB && nearL) return Handle.SW;
        if (nearB && nearR) return Handle.SE;
        if (nearT && insideX) return Handle.N;
        if (nearB && insideX) return Handle.S;
        if (nearL && insideY) return Handle.W;
        if (nearR && insideY) return Handle.E;
        if (rect.contains(x, y)) return Handle.MOVE;
        return Handle.NONE;
    }

    private void applyDrag(float x, float y, int width, int height) {
        float dx = x - grabX;
        float dy = y - grabY;
        RectF next = new RectF(startRect);
        switch (activeHandle) {
            case MOVE:
                next.offset(dx, dy);
                break;
            case N:
                next.top = startRect.top + dy;
                break;
            case S:
                next.bottom = startRect.bottom + dy;
                break;
            case W:
                next.left = startRect.left + dx;
                break;
            case E:
                next.right = startRect.right + dx;
                break;
            case NW:
                next.left = startRect.left + dx;
                next.top = startRect.top + dy;
                break;
            case NE:
                next.right = startRect.right + dx;
                next.top = startRect.top + dy;
                break;
            case SW:
                next.left = startRect.left + dx;
                next.bottom = startRect.bottom + dy;
                break;
            case SE:
                next.right = startRect.right + dx;
                next.bottom = startRect.bottom + dy;
                break;
            default:
                break;
        }
        if (next.right < next.left) {
            float t = next.left;
            next.left = next.right;
            next.right = t;
        }
        if (next.bottom < next.top) {
            float t = next.top;
            next.top = next.bottom;
            next.bottom = t;
        }
        LandscapeShooterCorners.clamp(next, width, height);
        rectFor(selected).set(next);
    }

    private RectF rectFor(Side side) {
        return side == Side.RIGHT ? rightRect : leftRect;
    }

    private static float dist2(float x1, float y1, float x2, float y2) {
        float dx = x1 - x2;
        float dy = y1 - y2;
        return dx * dx + dy * dy;
    }

    void draw(Canvas canvas, Paint paint, String leftLabel, String rightLabel) {
        drawRect(canvas, paint, leftRect, leftLabel, selected == Side.LEFT);
        drawRect(canvas, paint, rightRect, rightLabel, selected == Side.RIGHT);
    }

    private void drawRect(Canvas canvas, Paint paint, RectF rect, String label, boolean selected) {
        int fill = selected ? 0x6650dfdf : 0x443a7bd5;
        int stroke = selected ? 0xff50dfdf : 0xff7eb6ff;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        canvas.drawRect(rect, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, handleDrawSize * 0.15f));
        paint.setColor(stroke);
        canvas.drawRect(rect, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffffffff);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Math.max(28f, Math.min(rect.width(), rect.height()) * 0.18f));
        float textY = rect.centerY() - (paint.descent() + paint.ascent()) / 2f;
        canvas.drawText(label, rect.centerX(), textY, paint);

        if (selected) {
            drawHandle(canvas, paint, rect.left, rect.top);
            drawHandle(canvas, paint, rect.right, rect.top);
            drawHandle(canvas, paint, rect.left, rect.bottom);
            drawHandle(canvas, paint, rect.right, rect.bottom);
            drawHandle(canvas, paint, rect.centerX(), rect.top);
            drawHandle(canvas, paint, rect.centerX(), rect.bottom);
            drawHandle(canvas, paint, rect.left, rect.centerY());
            drawHandle(canvas, paint, rect.right, rect.centerY());
        }
    }

    private void drawHandle(Canvas canvas, Paint paint, float x, float y) {
        float s = handleDrawSize * 0.5f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffffffff);
        canvas.drawRect(x - s, y - s, x + s, y + s, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0xff50dfdf);
        paint.setStrokeWidth(Math.max(1f, handleDrawSize * 0.1f));
        canvas.drawRect(x - s, y - s, x + s, y + s, paint);
    }
}
