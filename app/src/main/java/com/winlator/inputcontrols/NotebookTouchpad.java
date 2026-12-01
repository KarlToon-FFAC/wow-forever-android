package com.winlator.inputcontrols;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.ViewConfiguration;
import com.winlator.widget.InputControlsView;
import com.winlator.xserver.Pointer;

final class NotebookTouchpad {
    private static final int MOVE = 0, LEFT = 1, RIGHT = 2, WHEEL = 3;
    private final int[] fingers = {-1, -1, -1, -1};
    private final InputControlsView view;
    private final ControlElement element;
    private final float scrollStep;
    private final int tapSlop;
    private float lastX, lastY, wheelY, wheelStartX, wheelStartY, wheelRemainder;
    private float moveStartX, moveStartY, remainderX, remainderY;
    private boolean tapCandidate, secondTap, draggingCenter, leftDown;
    private long lastTapTime = -1;
    private float lastTapX, lastTapY, leftX, leftY, leftRemainderX, leftRemainderY;
    private final int doubleTapSlop;
    private long downTime;
    private boolean wheelDragged;

    NotebookTouchpad(InputControlsView view, ControlElement element) {
        this.element = element;
        this.view = view;
        scrollStep = Math.max(1f, view.getResources().getDisplayMetrics().density * 14f);
        doubleTapSlop = ViewConfiguration.get(view.getContext()).getScaledDoubleTapSlop();
        tapSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    }

    int wheelPointer() { return fingers[WHEEL]; }
    private boolean wheelOnly() { return element.getType() == ControlElement.Type.MOUSE_WHEEL; }
    private boolean compact() { return element.getScale() <= 0.8f; }
    private float wheelLeft(Rect r) { return r.right - r.width() * (compact() ? 0.30f : 0.20f); }
    private float buttonTop(Rect r) { return r.bottom - r.height() * (compact() ? 0.40f : 0.27f); }
    private float buttonCenter(Rect r) { return (r.left + wheelLeft(r)) * 0.5f; }

    void draw(Canvas canvas, Rect r, Paint paint) {
        if (wheelOnly()) {
            float radius = r.width() * .28f;
            canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, radius, radius, paint);
            for (int i = -1; i <= 1; i++) {
                float y = r.exactCenterY() + i * r.height() * .12f;
                canvas.drawLine(r.left + r.width() * .26f, y, r.right - r.width() * .26f, y, paint);
            }
            return;
        }
        float side = wheelLeft(r), top = buttonTop(r), mid = buttonCenter(r);
        canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, 6, 6, paint);
        canvas.drawLine(side, r.top, side, r.bottom, paint);
        canvas.drawLine(r.left, top, side, top, paint);
        canvas.drawLine(mid, top, mid, r.bottom, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(r.height() * 0.16f);
        float baseline = (top + r.bottom - paint.ascent() - paint.descent()) / 2f;
        canvas.drawText("L", (r.left + mid) / 2f, baseline, paint);
        canvas.drawText("R", (mid + side) / 2f, baseline, paint);
        canvas.drawText("↕", (side + r.right) / 2f, r.exactCenterY(), paint);
    }

    boolean down(Rect r, int id, float x, float y) {
        if (!r.contains((int)x, (int)y)) return false;
        int part = wheelOnly() || x >= wheelLeft(r) ? WHEEL : y < buttonTop(r) ? MOVE : x < buttonCenter(r) ? LEFT : RIGHT;
        boolean alone = true;
        for (int finger : fingers) if (finger != -1) alone = false;
        if (!alone) {
            tapCandidate = false;
            secondTap = false;
        }
        if (fingers[part] != -1) return true;
        fingers[part] = id;
        if (part == LEFT) {
            leftX = x; leftY = y;
            leftRemainderX = leftRemainderY = 0;
            updateLeftButton();
        } else if (part == RIGHT) setButton(RIGHT, true);
        if (part == MOVE) {
            moveStartX = lastX = x;
            moveStartY = lastY = y;
            remainderX = remainderY = 0;
            tapCandidate = alone;
            downTime = android.os.SystemClock.uptimeMillis();
            secondTap = alone && lastTapTime >= 0 && downTime - lastTapTime <= ViewConfiguration.getDoubleTapTimeout()
                    && Math.hypot(x - lastTapX, y - lastTapY) <= doubleTapSlop;
        }
        lastTapTime = -1;
        if (part == WHEEL) {
            if (wheelOnly()) view.invalidate();
            wheelY = wheelStartY = y;
            wheelStartX = x;
            wheelRemainder = 0;
            wheelDragged = false;
        }
        return true;
    }

    boolean move(int id, float x, float y, float sensitivity) {
        if (fingers[MOVE] == id) {
            if (tapCandidate && Math.hypot(x - moveStartX, y - moveStartY) <= tapSlop) return true;
            tapCandidate = false;
            if (secondTap) {
                secondTap = false;
                draggingCenter = true;
                updateLeftButton();
            }
            remainderX += (x - lastX) * sensitivity;
            remainderY += (y - lastY) * sensitivity;
            int dx = (int)remainderX, dy = (int)remainderY;
            if (dx != 0 || dy != 0) view.getTouchpadView().movePointerFromLookThrough(dx, dy);
            remainderX -= dx;
            remainderY -= dy;
            lastX = x; lastY = y;
            return true;
        }
        if (fingers[WHEEL] == id) {
            wheelRemainder += (wheelY - y) * (wheelOnly() ? sensitivity : 1f);
            wheelY = y;
            wheelDragged |= Math.hypot(x - wheelStartX, y - wheelStartY) > tapSlop;
            int ticks = (int)(wheelRemainder / scrollStep);
            wheelRemainder -= ticks * scrollStep;
            if (ticks != 0) {
                wheelDragged = true;
                view.getTouchpadView().sendWheelTicks(ticks);
            }
            return true;
        }
        if (fingers[LEFT] == id) {
            leftRemainderX += (x - leftX) * sensitivity;
            leftRemainderY += (y - leftY) * sensitivity;
            int dx = (int) leftRemainderX, dy = (int) leftRemainderY;
            if (dx != 0 || dy != 0) view.getTouchpadView().movePointerFromLookThrough(dx, dy);
            leftRemainderX -= dx;
            leftRemainderY -= dy;
            leftX = x; leftY = y;
            return true;
        }
        return fingers[RIGHT] == id;
    }

    boolean up(int id) {
        for (int part = 0; part < fingers.length; part++) {
            if (fingers[part] != id) continue;
            fingers[part] = -1;
            if (part == LEFT) updateLeftButton();
            if (part == RIGHT) setButton(RIGHT, false);
            if (part == MOVE && draggingCenter) {
                draggingCenter = false;
                updateLeftButton();
            }
            if (part == MOVE && tapCandidate &&
                    android.os.SystemClock.uptimeMillis() - downTime < ViewConfiguration.getLongPressTimeout()) {
                setButton(LEFT, true);
                setButton(LEFT, false);
                lastTapTime = android.os.SystemClock.uptimeMillis();
                lastTapX = moveStartX;
                lastTapY = moveStartY;
            }
            if (part == WHEEL && wheelOnly()) view.invalidate();
            if (part == WHEEL && !wheelDragged) {
                view.getTouchpadView().sendMouseButton(Pointer.Button.BUTTON_MIDDLE, true);
                view.getTouchpadView().sendMouseButton(Pointer.Button.BUTTON_MIDDLE, false);
            }
            return true;
        }
        return false;
    }

    boolean cancelPointer(int id) {
        for (int part = 0; part < fingers.length; part++) {
            if (fingers[part] != id) continue;
            fingers[part] = -1;
            if (part == MOVE) draggingCenter = false;
            if (part == MOVE || part == LEFT) updateLeftButton();
            if (part == WHEEL && wheelOnly()) view.invalidate();
            if (part == RIGHT) setButton(RIGHT, false);
            tapCandidate = secondTap = false;
            lastTapTime = -1;
            return true;
        }
        return false;
    }

    boolean cancel() {
        boolean active = false;
        for (int id : fingers) if (id != -1) active |= cancelPointer(id);
        lastTapTime = -1;
        return active;
    }

    private void updateLeftButton() {
        boolean down = draggingCenter || fingers[LEFT] != -1;
        if (leftDown != down) setButton(LEFT, down);
        leftDown = down;
    }

    private void setButton(int part, boolean down) {
        view.getTouchpadView().sendMouseButton(part == LEFT ? Pointer.Button.BUTTON_LEFT : Pointer.Button.BUTTON_RIGHT, down);
    }
}
