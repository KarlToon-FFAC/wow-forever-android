package com.winlator.widget;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PointF;
import android.util.SparseArray;
import android.view.ViewConfiguration;

import app.gamenative.data.QuadrantDrag;
import app.gamenative.data.QuadrantTapTrigger;
import app.gamenative.data.ShooterQuadrant;
import com.winlator.inputcontrols.Binding;
import com.winlator.math.TouchMotionHysteresis;
import com.winlator.xserver.Pointer;
import java.util.EnumMap;
import java.util.function.BiConsumer;

/** Each finger keeps its initial quadrant and gesture until lift or cancellation. */
final class ShooterQuadrantInput {
    private final InputControlsView view;
    static final long TAP_TIMEOUT_MS = 250;
    private final int slop;
    private final float stickTapSlop;
    private final float doubleTapMoveSlop;
    private final TouchMotionHysteresis pointerMotion;
    private final PointF pointerRemainder = new PointF();
    private BiConsumer<Pointer.Button, Boolean> portraitMouseHoldListener;
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final SparseArray<Contact> contacts = new SparseArray<>();
    private final EnumMap<Binding, Integer> held = new EnumMap<>(Binding.class);
    private int mousePointer = -1;
    private final QuadrantDoubleTap doubleTaps;

    private static final class Contact {
        final ShooterQuadrant config;
        final float startX, startY;
        final long time;
        final int index;
        float lastX, lastY;
        boolean dragged, ownsStick, allowTap;
        /**
         * Whether a pointer drag may still turn into a held mouse button (mouselook / camera drag).
         * Independent of {@link #allowTap}: another finger already down (the movement thumb) makes this
         * contact a non-tap, but must never stop its drag from holding the right/left button.
         */
        boolean allowHold;
        Binding pressed = Binding.NONE;
        PortraitMouseHold mouseHold;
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
        pointerMotion = new TouchMotionHysteresis(density);
        stickTapSlop = Math.max(slop * 2f, density * 16f);
        // 32 dp between the two taps; 8 dp of movement on each one. Android's ~100 dp
        // double-tap slop would let two pokes anywhere in the same quadrant count.
        doubleTapMoveSlop = density * QuadrantDoubleTap.MOVE_SLOP_DP;
        doubleTaps = new QuadrantDoubleTap(density * QuadrantDoubleTap.SLOP_DP);
        grid.setColor(0xa6a9c4c7);
        grid.setStrokeWidth(Math.max(1f, density));
        grid.setPathEffect(new DashPathEffect(new float[]{6f * density, 5f * density}, 0));
    }

    void setPortraitMouseHoldListener(BiConsumer<Pointer.Button, Boolean> listener) {
        cancel();
        portraitMouseHoldListener = listener;
    }

    private void updateMouseHoldHint() {
        if (portraitMouseHoldListener == null) return;
        if (mousePointer != -1) {
            Contact owner = contacts.get(mousePointer);
            PortraitMouseHold hold = owner == null ? null : owner.mouseHold;
            portraitMouseHoldListener.accept(hold == null ? null : hold.visibleButton(),
                    hold != null && hold.isPressed());
            return;
        }
        for (int i = 0; i < contacts.size(); i++) {
            PortraitMouseHold hold = contacts.valueAt(i).mouseHold;
            if (hold != null && hold.visibleButton() != null) {
                portraitMouseHoldListener.accept(hold.visibleButton(), false);
                return;
            }
        }
        portraitMouseHoldListener.accept(null, false);
    }

    static long portraitMouseHoldMillis() {
        return Math.max(700L, ViewConfiguration.getLongPressTimeout());
    }

    /** Landscape classic-touchpad click-drag arming delay (shorter than portrait follow-finger). */
    static long landscapeMouseHoldMillis() {
        return Math.max(350L, ViewConfiguration.getLongPressTimeout() / 2);
    }

    static int index(float x, float y, int width, int height) {
        return index(x, y, width, 0, height);
    }

    /**
     * Four quadrants of the control dock only. {@code originY} is the top of that dock
     * (0 when the view itself is the dock). The game canvas above it is not part of the grid.
     */
    static int index(float x, float y, int width, int originY, int height) {
        float midY = originY + (height - originY) * .5f;
        return y < midY ? (x < width * .5f ? 1 : 0) : (x < width * .5f ? 2 : 3);
    }

    void draw(Canvas canvas, int width, int height) {
        draw(canvas, width, 0, height);
    }

    void draw(Canvas canvas, int width, int originY, int height) {
        float midY = originY + (height - originY) * .5f;
        canvas.drawLine(0, midY, width, midY, grid);
        canvas.drawLine(width * .5f, originY, width * .5f, height, grid);
    }

    void down(int id, float x, float y, long time, int index, ShooterQuadrant config, boolean allowTap) {
        Contact c = new Contact(config, x, y, time, index);
        c.allowTap = allowTap;
        c.allowHold = allowTap;
        if (contacts.size() != 0) {
            // A second finger while another is down is not a clean single-finger tap. Only the tap is
            // withdrawn: the drag keeps its mouse-button hold, or holding the movement thumb while
            // turning the camera with the right thumb would never press the right button.
            for (int i = 0; i < contacts.size(); i++) contacts.valueAt(i).allowTap = false;
            doubleTaps.clear();
            c.allowTap = false;
        } else {
            // Starting a tap in this quadrant cancels a half-finished double tap elsewhere.
            for (int i = 0; i < 4; i++) if (i != index) doubleTaps.reset(i);
        }
        contacts.put(id, c);
        Binding button = dragButton(c);
        if (portraitMouseHoldListener != null && button != Binding.NONE
                && (config.getDrag() == QuadrantDrag.POINTER || index < 2)) {
            c.mouseHold = new PortraitMouseHold((key, pressed) -> updateMouseHoldHint());
            c.mouseHold.schedule(mouseButton(button), time + holdMillis(c));
        }
    }

    void suppressPendingTaps() {
        doubleTaps.clear();
        for (int i = 0; i < contacts.size(); i++) {
            Contact c = contacts.valueAt(i);
            c.allowTap = false;
            c.allowHold = false;
            if (c.config.getDrag() == QuadrantDrag.POINTER && c.mouseHold != null && !c.dragged) {
                c.mouseHold.clear();
            }
        }
    }

    private static long holdMillis(Contact c) {
        return c.index < 2 ? portraitMouseHoldMillis() : ViewConfiguration.getLongPressTimeout();
    }

    private static Binding dragButton(Contact c) {
        switch (c.config.getDrag()) {
            case LEFT_DRAG: return Binding.MOUSE_LEFT_BUTTON;
            case RIGHT_DRAG: return Binding.MOUSE_RIGHT_BUTTON;
            case POINTER:
                if (c.allowHold) {
                    switch (c.config.getMouseHold()) {
                        case LEFT: return Binding.MOUSE_LEFT_BUTTON;
                        case RIGHT: return Binding.MOUSE_RIGHT_BUTTON;
                        default: break;
                    }
                }
                break;
            default: break;
        }
        return Binding.NONE;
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
            boolean doubleTap = c.config.getTapTrigger() == QuadrantTapTrigger.DOUBLE;
            long tapLimit = doubleTap ? QuadrantDoubleTap.TAP_MAX_MS : TAP_TIMEOUT_MS;
            boolean stickTap = !doubleTap && c.allowTap && !"NONE".equals(c.config.getTap()) &&
                    (drag == QuadrantDrag.RIGHT_STICK || drag == QuadrantDrag.MOVEMENT_STICK) &&
                    eventTime - c.time <= tapLimit;
            float moveSlop = doubleTap ? doubleTapMoveSlop : (stickTap ? stickTapSlop : slop);
            if (Math.hypot(x - c.startX, y - c.startY) <= moveSlop) return;
            c.dragged = true;
            if (doubleTap) doubleTaps.clear();
            switch (drag) {
                case MOVEMENT_STICK: c.ownsStick = view.startShooterJoystickPointer(id, c.startX, c.startY); break;
                case RIGHT_STICK: c.ownsStick = view.startRightJoystickPointer(id, c.startX, c.startY); break;
                case HOLD_KEY: press(c, Binding.fromString(c.config.getHeld())); break;
                case POINTER: case LEFT_DRAG: case RIGHT_DRAG:
                    if (mousePointer == -1) {
                        mousePointer = id;
                        // Decide once, on the first movement beyond touch slop. A pause
                        // during a normal pointer drag must never grab the target.
                        pointerMotion.reset(c.startX, c.startY);
                        pointerRemainder.set(0, 0);
                        boolean immediate = drag != QuadrantDrag.POINTER && c.index >= 2;
                        if (immediate || eventTime - c.time >= holdMillis(c)) {
                            press(c, dragButton(c));
                        }
                        if (portraitMouseHoldListener != null && c.pressed != Binding.NONE) {
                            if (c.mouseHold == null) {
                                c.mouseHold = new PortraitMouseHold((key, pressed) -> updateMouseHoldHint());
                            }
                            c.mouseHold.pressed(mouseButton(c.pressed));
                        } else {
                            if (c.mouseHold != null) c.mouseHold.clear();
                            updateMouseHoldHint();
                        }
                    } else if (c.mouseHold != null) {
                        c.mouseHold.clear();
                    }
                    break;
                default: break;
            }
        }
        if (c.ownsStick) {
            if (drag == QuadrantDrag.RIGHT_STICK) view.handleRightJoystickMove(x, y);
            else view.handleShooterJoystickMove(x, y);
        } else if (mousePointer == id) {
            if (portraitMouseHoldListener != null) {
                float previousX = pointerMotion.getX(), previousY = pointerMotion.getY();
                pointerMotion.update(x, y);
                float deltaX = pointerMotion.getX() - previousX, deltaY = pointerMotion.getY() - previousY;
                if (deltaX != 0 || deltaY != 0) {
                    float scale = sensitivity(c);
                    view.getTouchpadView().movePointerFromTouchpad(deltaX * scale, deltaY * scale, pointerRemainder);
                }
            } else if (x != c.lastX || y != c.lastY) {
                float scale = sensitivity(c);
                view.getTouchpadView().movePointerFromLookThrough((x - c.lastX) * scale, (y - c.lastY) * scale);
            }
        }
        c.lastX = x;
        c.lastY = y;
    }

    void finish(int id, float x, float y, long time, boolean canceled) {
        Contact c = contacts.get(id);
        if (c == null) return;
        if (!canceled) move(id, x, y, time);
        contacts.remove(id);
        if (mousePointer == id) {
            mousePointer = -1;
            updateMouseHoldHint();
        }
        if (c.ownsStick) {
            if (c.config.getDrag() == QuadrantDrag.RIGHT_STICK) view.releaseRightJoystick();
            else view.releaseShooterJoystick();
        }
        if (c.pressed != Binding.NONE) release(c.pressed);
        if (c.mouseHold != null) c.mouseHold.clear();
        boolean doubleTap = c.config.getTapTrigger() == QuadrantTapTrigger.DOUBLE;
        long tapLimit = doubleTap ? QuadrantDoubleTap.TAP_MAX_MS : TAP_TIMEOUT_MS;
        boolean validTap = !canceled && c.allowTap && !c.dragged && time >= c.time && time - c.time <= tapLimit;
        if (doubleTap) {
            // A double-tap quadrant fires only on the second valid tap; a lone tap does nothing.
            if (!validTap || "NONE".equals(c.config.getTap())) {
                doubleTaps.reset(c.index);
                validTap = false;
            } else {
                validTap = doubleTaps.onTap(c.index, c.startX, c.startY, c.time, time);
            }
        }
        if (validTap) {
            Binding tap = Binding.fromString(c.config.getTap());
            if (tap != Binding.NONE && !held.containsKey(tap)) {
                view.performTapHaptic();
                if (mouseButton(tap) != null) {
                    send(tap, true);
                    send(tap, false);
                } else view.pulseZoneTap(tap);
            }
        }
    }

    void cancel() {
        while (contacts.size() > 0) finish(contacts.keyAt(0), 0, 0, 0, true);
        doubleTaps.clear();
    }

    /** Per-quadrant touchpad speed for pointer drags (Ⅰ/Ⅱ by default); 1.0 keeps legacy motion. */
    static float sensitivity(ShooterQuadrant config) {
        if (!config.getUsesTouchpadSensitivity()) return 1f;
        return ShooterQuadrant.Companion.normalizeSensitivity(config.getSensitivity());
    }

    private static float sensitivity(Contact c) { return sensitivity(c.config); }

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
