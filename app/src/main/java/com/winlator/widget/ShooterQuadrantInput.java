package com.winlator.widget;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.util.SparseArray;
import android.view.ViewConfiguration;

import app.gamenative.data.QuadrantDrag;
import app.gamenative.data.ShooterQuadrant;
import com.winlator.inputcontrols.Binding;
import com.winlator.xserver.Pointer;
import java.util.EnumMap;

/** Each finger keeps its initial quadrant and gesture until lift or cancellation. */
final class ShooterQuadrantInput {
    private final InputControlsView view;
    static final long TAP_TIMEOUT_MS = 250;
    private final int slop;
    private final float stickTapSlop;
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SparseArray<Contact> contacts = new SparseArray<>();
    private final EnumMap<Binding, Integer> held = new EnumMap<>(Binding.class);
    private int mousePointer = -1;

    private static final class Contact {
        final ShooterQuadrant config;
        final float startX, startY;
        final long time;
        final int index;
        float lastX, lastY;
        boolean dragged, ownsStick, allowTap;
        Binding pressed = Binding.NONE;
        Contact(ShooterQuadrant config, float x, float y, long time, int index) {
            this.config = config;
            this.time = time;
            this.index = index;
            startX = lastX = x;
            startY = lastY = y;
        }
    }

    ShooterQuadrantInput(InputControlsView view) {
        this.view = view;
        slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        float density = view.getResources().getDisplayMetrics().density;
        stickTapSlop = Math.max(slop * 2f, density * 16f);
        grid.setColor(0xa6a9c4c7);
        grid.setStrokeWidth(Math.max(1f, density));
        grid.setPathEffect(new DashPathEffect(new float[]{6f * density, 5f * density}, 0));
    }

    static long portraitMouseHoldMillis() {
        return Math.max(700L, ViewConfiguration.getLongPressTimeout());
    }

    static int index(float x, float y, int width, int height) {
        return y < height * .5f ? (x < width * .5f ? 1 : 0) : (x < width * .5f ? 2 : 3);
    }

    void draw(Canvas canvas, int width, int height) {
        canvas.drawLine(0, height * .5f, width, height * .5f, grid);
        canvas.drawLine(width * .5f, 0, width * .5f, height, grid);
    }

    void down(int id, float x, float y, long time, int index, ShooterQuadrant config, boolean allowTap) {
        Contact c = new Contact(config, x, y, time, index);
        c.allowTap = allowTap;
        contacts.put(id, c);
    }

    void suppressPendingTaps() {
        for (int i = 0; i < contacts.size(); i++) contacts.valueAt(i).allowTap = false;
    }

    boolean tracks(int id) { return contacts.get(id) != null; }
    boolean active() { return contacts.size() != 0; }

    void move(int id, float x, float y, long eventTime) {
        Contact c = contacts.get(id);
        if (c == null) return;
        QuadrantDrag drag = c.config.getDrag();
        if (!c.dragged) {
            // A thumb lifts over a larger area than a fingertip. While a mapped
            // tap is still possible, keep small corrections out of the stick path.
            boolean stickTap = c.allowTap && !"NONE".equals(c.config.getTap()) &&
                    (drag == QuadrantDrag.RIGHT_STICK || drag == QuadrantDrag.MOVEMENT_STICK) &&
                    eventTime - c.time <= TAP_TIMEOUT_MS;
            if (Math.hypot(x - c.startX, y - c.startY) <= (stickTap ? stickTapSlop : slop)) return;
            c.dragged = true;
            switch (drag) {
                case MOVEMENT_STICK: c.ownsStick = view.startShooterJoystickPointer(id, c.startX, c.startY); break;
                case RIGHT_STICK: c.ownsStick = view.startRightJoystickPointer(id, c.startX, c.startY); break;
                case HOLD_KEY: press(c, Binding.fromString(c.config.getHeld())); break;
                case POINTER: case LEFT_DRAG: case RIGHT_DRAG:
                    if (mousePointer == -1) {
                        mousePointer = id;
                        // Decide once, on the first movement beyond touch slop. A pause
                        // during a normal pointer drag must never grab the target.
                        boolean upper = c.index < 2;
                        long holdMillis = upper ? portraitMouseHoldMillis() : ViewConfiguration.getLongPressTimeout();
                        boolean heldBeforeMoving = eventTime - c.time >= holdMillis;
                        if (drag == QuadrantDrag.POINTER && c.allowTap && heldBeforeMoving) {
                            switch (c.config.getMouseHold()) {
                                case LEFT: press(c, Binding.MOUSE_LEFT_BUTTON); break;
                                case RIGHT: press(c, Binding.MOUSE_RIGHT_BUTTON); break;
                                default: break;
                            }
                        } else if (drag != QuadrantDrag.POINTER && (!upper || heldBeforeMoving)) {
                            press(c, drag == QuadrantDrag.LEFT_DRAG ? Binding.MOUSE_LEFT_BUTTON : Binding.MOUSE_RIGHT_BUTTON);
                        }
                    }
                    break;
                default: break;
            }
        }
        if (c.ownsStick) {
            if (drag == QuadrantDrag.RIGHT_STICK) view.handleRightJoystickMove(x, y);
            else view.handleShooterJoystickMove(x, y);
        } else if (mousePointer == id && (x != c.lastX || y != c.lastY)) {
            view.getTouchpadView().movePointerFromLookThrough(x - c.lastX, y - c.lastY);
        }
        c.lastX = x;
        c.lastY = y;
    }

    void finish(int id, float x, float y, long time, boolean canceled) {
        Contact c = contacts.get(id);
        if (c == null) return;
        if (!canceled) move(id, x, y, time);
        contacts.remove(id);
        if (mousePointer == id) mousePointer = -1;
        if (c.ownsStick) {
            if (c.config.getDrag() == QuadrantDrag.RIGHT_STICK) view.releaseRightJoystick();
            else view.releaseShooterJoystick();
        }
        if (c.pressed != Binding.NONE) release(c.pressed);
        if (!canceled && c.allowTap && !c.dragged && time >= c.time && time - c.time <= TAP_TIMEOUT_MS) {
            Binding tap = Binding.fromString(c.config.getTap());
            if (tap != Binding.NONE && !held.containsKey(tap)) {
                if (mouseButton(tap) != null) {
                    send(tap, true);
                    send(tap, false);
                } else view.pulseZoneTap(tap);
            }
        }
    }

    void cancel() {
        while (contacts.size() > 0) finish(contacts.keyAt(0), 0, 0, 0, true);
    }

    private void press(Contact c, Binding binding) {
        if (binding == Binding.NONE) return;
        c.pressed = binding;
        int count = held.containsKey(binding) ? held.get(binding) : 0;
        held.put(binding, count + 1);
        if (count == 0) send(binding, true);
    }

    private void release(Binding binding) {
        int count = held.get(binding) - 1;
        if (count == 0) {
            held.remove(binding);
            send(binding, false);
        } else held.put(binding, count);
    }

    private static Pointer.Button mouseButton(Binding binding) {
        switch (binding) {
            case MOUSE_LEFT_BUTTON: return Pointer.Button.BUTTON_LEFT;
            case MOUSE_RIGHT_BUTTON: return Pointer.Button.BUTTON_RIGHT;
            case MOUSE_MIDDLE_BUTTON: return Pointer.Button.BUTTON_MIDDLE;
            default: return null;
        }
    }

    private void send(Binding binding, boolean pressed) {
        Pointer.Button button = mouseButton(binding);
        if (button != null) view.getTouchpadView().sendMouseButton(button, pressed);
        else view.handleInputEvent(binding, pressed);
    }
}
