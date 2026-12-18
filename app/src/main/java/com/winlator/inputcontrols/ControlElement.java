package com.winlator.inputcontrols;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;

import androidx.core.graphics.ColorUtils;

import com.winlator.core.CubicBezierInterpolator;
import com.winlator.math.Mathf;
import com.winlator.widget.InputControlsView;
import com.winlator.widget.TouchpadView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public class ControlElement {
    public static final float STICK_DEAD_ZONE = 0.15f;
    public static final float DPAD_DEAD_ZONE = 0.3f;
    public static final float STICK_SENSITIVITY = 3.0f;
    public static final float TRACKPAD_MIN_SPEED = 0.8f;
    public static final float TRACKPAD_MAX_SPEED = 20.0f;
    public static final byte TRACKPAD_ACCELERATION_THRESHOLD = 4;
    public static final short BUTTON_MIN_TIME_TO_KEEP_PRESSED = 300;
    public static final int DEFAULT_BUTTON_COLOR = 0x00ffffff;
    /** Negative sentinel: no filled background (outline-only buttons, historical default). */
    public static final int DEFAULT_BUTTON_FILL_COLOR = -1;
    public static final int DEFAULT_BUTTON_ACTIVE_COLOR = 0x00ffffff;
    public static final float INHERIT_BUTTON_OPACITY = -1.0f;
    public static final float DEFAULT_BUTTON_STROKE_SCALE = 1.0f;
    public static final boolean DEFAULT_LOOK_THROUGH = false;
    public enum Type {
        BUTTON, D_PAD, RANGE_BUTTON, STICK, TRACKPAD, SHOOTER_MODE, MODE_SHIFT, NOTEBOOK_TOUCHPAD, MOUSE_WHEEL, PARTY_MONITOR, ENEMY_MONITOR;

        public static String[] names() {
            Type[] types = values();
            String[] names = new String[types.length];
            for (int i = 0; i < types.length; i++) names[i] = types[i].name().replace("_", "-");
            return names;
        }
    }
    public enum Shape {
        CIRCLE, RECT, ROUND_RECT, SQUARE;

        public static String[] names() {
            Shape[] shapes = values();
            String[] names = new String[shapes.length];
            for (int i = 0; i < shapes.length; i++) names[i] = shapes[i].name().replace("_", " ");
            return names;
        }
    }
    public enum Range {
        FROM_A_TO_Z(26), FROM_0_TO_9(10), FROM_F1_TO_F12(12), FROM_NP0_TO_NP9(10);
        public final byte max;

        Range(int max) {
            this.max = (byte)max;
        }

        public static String[] names() {
            Range[] ranges = values();
            String[] names = new String[ranges.length];
            for (int i = 0; i < ranges.length; i++) names[i] = ranges[i].name().replace("_", " ");
            return names;
        }
    }
    private final InputControlsView inputControlsView;
    private Type type = Type.BUTTON;
    private final EnumSet<ControlLayer> controlLayers = EnumSet.of(ControlLayer.SHARED);
    private ControlLayer modeShiftTarget = ControlLayer.A;
    private Shape shape = Shape.CIRCLE;
    private BindingCombo[] bindings = {BindingCombo.none(), BindingCombo.none(), BindingCombo.none(), BindingCombo.none()};
    private Object[] bindingSources = createBindingSources(bindings.length);
    private float scale = 1.0f;
    private String parentCanvasId = "";
    private String layoutMenuId = "";
    private int menuWidthPercent = 75, menuHeightPercent = 65;
    private float canvasX = .5f, canvasY = .5f;

    public boolean isLayoutMenu() { return !layoutMenuId.isEmpty(); }
    public String getLayoutMenuId() { return layoutMenuId; }
    public String getParentCanvasId() { return parentCanvasId; }
    public void setParentCanvasId(String id) { parentCanvasId = id; }
    public void createLayoutMenuId() { layoutMenuId = java.util.UUID.randomUUID().toString(); }
    public int getMenuWidthPercent() { return menuWidthPercent; }
    public int getMenuHeightPercent() { return menuHeightPercent; }
    public void setMenuSize(int width, int height) {
        menuWidthPercent = Math.max(30, Math.min(100, width));
        menuHeightPercent = Math.max(30, Math.min(100, height));
    }

    public void readCanvas(JSONObject data) {
        parentCanvasId = data.optString("parentCanvas", "");
        layoutMenuId = data.optString("layoutMenu", "");
        setMenuSize(data.optInt("menuWidth", 75), data.optInt("menuHeight", 65));
        canvasX = Mathf.clamp((float)data.optDouble("x", .5), 0f, 1f);
        canvasY = Mathf.clamp((float)data.optDouble("y", .5), 0f, 1f);
    }

    public void projectIntoCanvas(Rect content) {
        int px = content.left + Math.round(canvasX * content.width());
        int py = content.top + Math.round(canvasY * content.height());
        if (px != x || py != y) { setX(px); setY(py); }
    }

    public void saveCanvasPosition(Rect content) {
        canvasX = Mathf.clamp((float)(x - content.left) / Math.max(1, content.width()), 0f, 1f);
        canvasY = Mathf.clamp((float)(y - content.top) / Math.max(1, content.height()), 0f, 1f);
        projectIntoCanvas(content);
    }

    private short x;
    private short y;
    private boolean selected = false;
    private boolean toggleSwitch = false;
    private boolean scrollLocked = false;
    private int currentPointerId = -1;
    private boolean currentPointerActivatedButtonBindings = false;
    private final Rect boundingBox = new Rect();
    private boolean[] states = new boolean[4];
    private boolean[] gamepadAxisActive = new boolean[4];
    private boolean radialMenuTouchActive = false;
    private String radialMenuId = RadialMenu.DEFAULT_ID;
    private boolean boundingBoxNeedsUpdate = true;
    private String text = "";
    private NotebookTouchpad notebook;
    public boolean usesTouchpadSurface() { return type == Type.NOTEBOOK_TOUCHPAD || type == Type.MOUSE_WHEEL; }
    private NotebookTouchpad notebook() {
        if (notebook == null) notebook = new NotebookTouchpad(inputControlsView, this);
        return notebook;
    }

    public static final float DEFAULT_ICON_LABEL_SCALE = 1.0f;
    public static final float MIN_ICON_LABEL_SCALE = 0.5f;
    public static final float MAX_ICON_LABEL_SCALE = 2.5f;

    private byte iconId;
    private boolean showIconLabel;
    private float iconLabelScale = DEFAULT_ICON_LABEL_SCALE;
    private float touchpadSensitivity = 1.0f;
    private float stickSensitivityX = 1.0f, stickSensitivityY = 1.0f;

    // A missing override preserves the old 1% analog and 15% digital thresholds independently.
    private float stickDeadzoneX = -1f, stickDeadzoneY = -1f;
    public float getStickDeadzoneX() { return stickDeadzoneX; }
    public float getStickDeadzoneY() { return stickDeadzoneY; }
    public void setStickDeadzones(float horizontal, float vertical) {
        stickDeadzoneX = normalizeDeadzone(horizontal);
        stickDeadzoneY = normalizeDeadzone(vertical);
    }
    private static float normalizeDeadzone(float value) {
        return Float.isFinite(value) && value >= 0f ? Math.min(value, .75f) : -1f;
    }
    public float defaultStickDeadzone(boolean horizontal) {
        BindingCombo combo = getBindingComboAt(horizontal ? 1 : 0);
        return !combo.isSequence() && findGamepadAxisBinding(combo) != Binding.NONE ? .01f : STICK_DEAD_ZONE;
    }
    public float getStickSensitivityX() { return stickSensitivityX; }
    public float getStickSensitivityY() { return stickSensitivityY; }

    public void setStickSensitivity(float horizontal, float vertical) {
        stickSensitivityX = Float.isNaN(horizontal) ? 1.0f : Mathf.clamp(horizontal, 0.1f, 5.0f);
        stickSensitivityY = Float.isNaN(vertical) ? 1.0f : Mathf.clamp(vertical, 0.1f, 5.0f);
    }
    public boolean getShowIconLabel() { return showIconLabel; }
    public void setShowIconLabel(boolean value) { showIconLabel = value; }
    public float getIconLabelScale() { return iconLabelScale; }
    public void setIconLabelScale(float value) {
        iconLabelScale = Float.isNaN(value) ? DEFAULT_ICON_LABEL_SCALE : Mathf.clamp(value, MIN_ICON_LABEL_SCALE, MAX_ICON_LABEL_SCALE);
    }
    public float getTouchpadSensitivity() { return touchpadSensitivity; }
    public void setTouchpadSensitivity(float value) {
        touchpadSensitivity = Float.isNaN(value) ? 1f : Math.max(.1f, Math.min(3f, value));
    }

    private String wowIconKey = "";
    private int actionBarSlot;
    private boolean activateOnRelease;
    private boolean releaseArmed;
    private boolean gamepadPulse;
    private final Runnable previewAfterHold = () -> showReleasePreview();
    private final Runnable endGamepadPulse = () -> finishGamepadPulse();
    public boolean isActivateOnRelease() { return activateOnRelease; }
    public void setActivateOnRelease(boolean value) { activateOnRelease = value; }
    public boolean supportsTriggerTiming() { return type == Type.BUTTON && !isRadialMenuButton(); }
    public boolean hasReleaseGesture() { return releaseArmed || gamepadPulse; }

    // ---- Long-press slide-to-lock auto repeat (连发) ----
    public static final int AUTO_REPEAT_MIN_MS = 100;
    public static final int AUTO_REPEAT_MAX_MS = 3000;
    public static final int AUTO_REPEAT_STEP_MS = 100;
    public static final int DEFAULT_AUTO_REPEAT_INTERVAL_MS = 1500;
    public static final long AUTO_REPEAT_LOCK_DELAY_MS = 380;
    public static final long AUTO_REPEAT_TAP_HOLD_MS = 60;
    private static final int AUTO_REPEAT_GOLD = 0xFFD54F;
    public enum AutoRepeatLockMode {
        REPEAT,
        HOLD;
        public static AutoRepeatLockMode fromJson(String value) {
            if (value != null && value.equalsIgnoreCase("HOLD")) return HOLD;
            return REPEAT;
        }
    }
    private boolean autoRepeatEnabled;
    private AutoRepeatLockMode autoRepeatLockMode = AutoRepeatLockMode.REPEAT;
    private int autoRepeatIntervalMs = DEFAULT_AUTO_REPEAT_INTERVAL_MS;
    private boolean lockGesturePending, lockBadgeShown, lockBadgeHot;
    private boolean autoRepeatLocked, autoRepeatTapDown, autoRepeatSwallowTouch;
    private float lockDownX, lockDownY, lockLastX, lockLastY;
    private final PointF lockCenter = new PointF();
    private final Runnable showLockBadgeRunnable = () -> showAutoRepeatLockBadge();
    private final Runnable autoRepeatTick = () -> fireAutoRepeatTap();
    private final Runnable autoRepeatRelease = () -> releaseAutoRepeatTap();

    public static int clampAutoRepeatInterval(int ms) {
        int stepped = Math.round(ms / (float)AUTO_REPEAT_STEP_MS) * AUTO_REPEAT_STEP_MS;
        return Math.max(AUTO_REPEAT_MIN_MS, Math.min(AUTO_REPEAT_MAX_MS, stepped));
    }
    public boolean isAutoRepeatEnabled() { return autoRepeatEnabled; }
    public void setAutoRepeatEnabled(boolean enabled) {
        autoRepeatEnabled = enabled;
        if (!enabled) { endLockGesture(); stopAutoRepeat(); }
    }
    public int getAutoRepeatIntervalMs() { return autoRepeatIntervalMs; }
    public void setAutoRepeatIntervalMs(int ms) { autoRepeatIntervalMs = clampAutoRepeatInterval(ms); }
    public AutoRepeatLockMode getAutoRepeatLockMode() { return autoRepeatLockMode; }
    public void setAutoRepeatLockMode(AutoRepeatLockMode mode) {
        AutoRepeatLockMode next = mode != null ? mode : AutoRepeatLockMode.REPEAT;
        if (autoRepeatLockMode != next && autoRepeatLocked) stopAutoRepeat();
        autoRepeatLockMode = next;
    }
    public boolean isAutoRepeatHoldMode() { return autoRepeatLockMode == AutoRepeatLockMode.HOLD; }
    /** Hold duration for one auto-repeat tap; always shorter than the interval so key-up precedes the next key-down. */
    public int autoRepeatTapHoldMs() {
        return Math.min((int)AUTO_REPEAT_TAP_HOLD_MS, Math.max(1, autoRepeatIntervalMs / 2));
    }
    /** Ordinary press buttons only: toggles, radial menus, L3/R3 latches, gyro modifiers and menus keep their own gestures. */
    public boolean supportsAutoRepeat() {
        return type == Type.BUTTON && !isLayoutMenu() && !isRadialMenuButton() && !usesToggleSwitch()
                && !isKeepButtonPressedAfterMinTime() && !isGyroModifierControl() && !isAppActionControl();
    }
    private boolean autoRepeatGestureAvailable() {
        return autoRepeatEnabled && supportsAutoRepeat() && !inputControlsView.isEditMode();
    }
    public boolean isAutoRepeatLocked() { return autoRepeatLocked; }
    public boolean isAutoRepeatLockBadgeShown() { return lockBadgeShown; }
    public boolean isAutoRepeatLockBadgeHot() { return lockBadgeHot; }
    public PointF getAutoRepeatLockCenter() { return new PointF(lockCenter.x, lockCenter.y); }
    public float getAutoRepeatLockRadius() { return autoRepeatDp(22); }
    public float getAutoRepeatLockHitRadius() { return getAutoRepeatLockRadius() + autoRepeatDp(16); }

    private static float autoRepeatDp(float dp) {
        float density = android.content.res.Resources.getSystem().getDisplayMetrics().density;
        return dp * (density > 0f ? density : 1f);
    }

    private void beginLockGesture(float x, float y) {
        endLockGesture();
        lockDownX = lockLastX = x;
        lockDownY = lockLastY = y;
        lockGesturePending = true;
        inputControlsView.postDelayed(showLockBadgeRunnable, AUTO_REPEAT_LOCK_DELAY_MS);
    }

    private void showAutoRepeatLockBadge() {
        if (!lockGesturePending || currentPointerId == -1 || !autoRepeatGestureAvailable()) return;
        lockGesturePending = false;
        Rect box = getBoundingBox();
        float radius = getAutoRepeatLockRadius();
        float gap = autoRepeatDp(12);
        float cx = box.centerX();
        float cy = box.top - gap - radius;
        if (cy - radius < 0) cy = box.bottom + gap + radius; // no room above: flip below the button
        int width = inputControlsView.getWidth();
        if (width > radius * 2) cx = Math.max(radius, Math.min(width - radius, cx));
        lockCenter.set(cx, cy);
        lockBadgeShown = true;
        lockBadgeHot = isOnLockBadge(lockLastX, lockLastY);
        inputControlsView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        inputControlsView.invalidate();
    }

    private boolean isOnLockBadge(float x, float y) {
        float dx = x - lockCenter.x, dy = y - lockCenter.y, r = getAutoRepeatLockHitRadius();
        return dx * dx + dy * dy <= r * r;
    }

    /** Feeds pointer motion into the lock gesture. Returns true while the lock badge owns this pointer. */
    public boolean trackAutoRepeatPointer(int pointerId, float x, float y) {
        if (pointerId != currentPointerId || type != Type.BUTTON) return false;
        lockLastX = x;
        lockLastY = y;
        if (lockGesturePending) {
            float dx = x - lockDownX, dy = y - lockDownY, slop = autoRepeatDp(12);
            if (dx * dx + dy * dy > slop * slop) {
                lockGesturePending = false; // dragging (e.g. look-through) is not a long-press
                inputControlsView.removeCallbacks(showLockBadgeRunnable);
            }
            return false;
        }
        if (!lockBadgeShown) return false;
        boolean hot = isOnLockBadge(x, y);
        if (hot != lockBadgeHot) {
            lockBadgeHot = hot;
            if (hot) inputControlsView.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
            inputControlsView.invalidate();
        }
        return true;
    }

    private void endLockGesture() {
        if (lockGesturePending) inputControlsView.removeCallbacks(showLockBadgeRunnable);
        lockGesturePending = false;
        if (lockBadgeShown) {
            lockBadgeShown = false;
            lockBadgeHot = false;
            inputControlsView.invalidate();
        }
    }

    private void startAutoRepeat(boolean pressNow) {
        autoRepeatLocked = true;
        inputControlsView.removeCallbacks(autoRepeatTick);
        if (autoRepeatLockMode == AutoRepeatLockMode.HOLD) {
            if (pressNow && !autoRepeatTapDown) {
                autoRepeatTapDown = true;
                handleBindingInputEvent(0, true);
                handleBindingInputEvent(1, true);
                inputControlsView.flushPendingGamepad();
            }
        } else if (pressNow) {
            fireAutoRepeatTap();
        } else {
            inputControlsView.postDelayed(autoRepeatTick, autoRepeatIntervalMs);
        }
        inputControlsView.invalidate();
    }

    private void fireAutoRepeatTap() {
        if (!autoRepeatLocked || autoRepeatLockMode == AutoRepeatLockMode.HOLD) return;
        if (autoRepeatTapDown) releaseAutoRepeatTap();
        autoRepeatTapDown = true;
        handleBindingInputEvent(0, true);
        handleBindingInputEvent(1, true);
        inputControlsView.flushPendingGamepad();
        inputControlsView.postDelayed(autoRepeatRelease, autoRepeatTapHoldMs());
        inputControlsView.postDelayed(autoRepeatTick, autoRepeatIntervalMs);
        inputControlsView.invalidate();
    }

    private void releaseAutoRepeatTap() {
        if (!autoRepeatTapDown) return;
        autoRepeatTapDown = false;
        inputControlsView.removeCallbacks(autoRepeatRelease);
        handleBindingInputEvent(0, false);
        handleBindingInputEvent(1, false);
        inputControlsView.flushPendingGamepad();
        inputControlsView.invalidate();
    }

    /** Stops a locked auto repeat, releasing any in-flight tap. Returns true when one was running. */
    public boolean stopAutoRepeat() {
        if (!autoRepeatLocked && !autoRepeatTapDown) return false;
        autoRepeatLocked = false;
        inputControlsView.removeCallbacks(autoRepeatTick);
        releaseAutoRepeatTap();
        inputControlsView.invalidate();
        return true;
    }

    private void drawAutoRepeatOutline(Canvas canvas, Paint paint, Rect box, float outset) {
        float cx = box.centerX(), cy = box.centerY();
        switch (shape) {
            case CIRCLE:
                canvas.drawCircle(cx, cy, box.width() * 0.5f + outset, paint);
                break;
            case RECT:
                canvas.drawRect(box.left - outset, box.top - outset, box.right + outset, box.bottom + outset, paint);
                break;
            case ROUND_RECT: {
                float radius = box.height() * 0.5f + outset;
                canvas.drawRoundRect(box.left - outset, box.top - outset, box.right + outset, box.bottom + outset, radius, radius, paint);
                break;
            }
            case SQUARE: {
                float radius = inputControlsView.getSnappingSize() * 0.75f * scale + outset;
                canvas.drawRoundRect(box.left - outset, box.top - outset, box.right + outset, box.bottom + outset, radius, radius, paint);
                break;
            }
        }
    }

    /** Golden edge glow shown while locked; auto-repeat brightens on each tap, hold mode stays a steady gold border. */
    private void drawAutoRepeatGlow(Canvas canvas, Paint paint, Rect box, float strokeWidth) {
        Paint.Style style = paint.getStyle();
        int color = paint.getColor();
        float width = paint.getStrokeWidth();
        boolean flash = autoRepeatLockMode == AutoRepeatLockMode.REPEAT && autoRepeatTapDown;
        float unit = Math.max(1.5f, inputControlsView.getSnappingSize() * 0.32f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(unit * 1.6f);
        int layers = 4;
        for (int i = layers; i >= 1; i--) {
            int alpha = Math.round((flash ? 170 : 110) * (layers - i + 1) / (float)layers);
            paint.setColor((alpha << 24) | AUTO_REPEAT_GOLD);
            drawAutoRepeatOutline(canvas, paint, box, unit * i);
        }
        paint.setStrokeWidth(Math.max(strokeWidth, unit) * (flash ? 1.5f : 1.15f));
        paint.setColor(flash ? 0xFFFFF3B0 : 0xFF000000 | AUTO_REPEAT_GOLD);
        drawAutoRepeatOutline(canvas, paint, box, 0f);
        paint.setStyle(style);
        paint.setColor(color);
        paint.setStrokeWidth(width);
    }

    /** Floating lock badge above the held button; turns solid gold while the finger is over it. */
    public void drawAutoRepeatLockBadge(Canvas canvas, Paint paint) {
        if (!lockBadgeShown) return;
        Paint.Style style = paint.getStyle();
        int color = paint.getColor();
        float width = paint.getStrokeWidth();
        float r = getAutoRepeatLockRadius() * (lockBadgeHot ? 1.18f : 1f);
        float cx = lockCenter.x, cy = lockCenter.y;
        paint.setStyle(Paint.Style.FILL);
        if (lockBadgeHot) {
            paint.setColor(0x66000000 | AUTO_REPEAT_GOLD);
            canvas.drawCircle(cx, cy, r * 1.32f, paint);
        }
        paint.setColor(lockBadgeHot ? 0xFFFFC83D : 0xD8202024);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(r * 0.1f);
        paint.setColor(lockBadgeHot ? 0xFFFFF3B0 : 0xFF000000 | AUTO_REPEAT_GOLD);
        canvas.drawCircle(cx, cy, r, paint);
        int glyph = lockBadgeHot ? 0xFF2A1E00 : 0xFF000000 | AUTO_REPEAT_GOLD;
        paint.setColor(glyph);
        paint.setStrokeWidth(r * 0.13f);
        float bodyTop = cy - r * 0.12f;
        canvas.drawArc(cx - r * 0.28f, cy - r * 0.6f, cx + r * 0.28f, cy + r * 0.0f, 180f, 180f, false, paint);
        canvas.drawLine(cx - r * 0.28f, cy - r * 0.3f, cx - r * 0.28f, bodyTop, paint);
        canvas.drawLine(cx + r * 0.28f, cy - r * 0.3f, cx + r * 0.28f, bodyTop, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRoundRect(cx - r * 0.45f, bodyTop, cx + r * 0.45f, cy + r * 0.5f, r * 0.12f, r * 0.12f, paint);
        paint.setColor(lockBadgeHot ? 0xFFFFC83D : 0xD8202024);
        canvas.drawCircle(cx, cy + r * 0.16f, r * 0.1f, paint);
        paint.setStyle(style);
        paint.setColor(color);
        paint.setStrokeWidth(width);
    }

    private void showReleasePreview() {
        if (releaseArmed) inputControlsView.showButtonPreview(this);
    }

    private void finishGamepadPulse() {
        if (!gamepadPulse) return;
        gamepadPulse = false;
        inputControlsView.removeCallbacks(endGamepadPulse);
        handleBindingInputEvent(0, false);
        handleBindingInputEvent(1, false);
        inputControlsView.flushPendingGamepad();
    }

    private void clearReleasePreview() {
        if (!releaseArmed) return;
        releaseArmed = false;
        inputControlsView.removeCallbacks(previewAfterHold);
        inputControlsView.hideActionPreview(this);
    }

    public void cancelReleaseOutside(int pointer, float x, float y) {
        if (releaseArmed && currentPointerId == pointer && !lockBadgeShown && !containsPoint(x, y)) cancelTouch();
    }

    private boolean needsGamepadPulse() {
        if (usesActionBar() || usesToggleSwitch()) return false;
        for (int i = 0; i < 2; i++) {
            BindingCombo combo = getBindingComboAt(i);
            if (combo.isSequence()) continue;
            for (Binding binding : combo.getBindings()) if (binding.isGamepad()) return true;
        }
        return false;
    }
    private BindingCombo pressedActionBarKey = BindingCombo.none();
    public int getActionBarSlot() { return actionBarSlot; }
    public void setActionBarSlot(int slot) { actionBarSlot = app.gamenative.actionbar.ActionBarSlot.valid(slot); }
    private boolean usesActionBar() { return type == Type.BUTTON && actionBarSlot > 0; }
    private final Rect wowIconBounds = new Rect();

    public String getWowIconKey() { return wowIconKey; }

    public void setWowIconKey(String key) { wowIconKey = key == null ? "" : key; }
    private Range range;
    private byte orientation;
    private PointF currentPosition;
    private RangeScroller scroller;
    private CubicBezierInterpolator interpolator;
    private Object touchTime;
    private String shooterMovementType = "wasd";
    private String shooterLookType = "mouse";
    private float shooterLookSensitivity = 1.0f;
    private float shooterJoystickSize = 1.0f;
    private int buttonColor = DEFAULT_BUTTON_COLOR;
    /** RGB fill behind the outline; [DEFAULT_BUTTON_FILL_COLOR] (-1) means no fill. */
    private int buttonFillColor = DEFAULT_BUTTON_FILL_COLOR;
    private int buttonActiveColor = DEFAULT_BUTTON_ACTIVE_COLOR;
    private boolean buttonActiveColorCustom = false;
    private float buttonOpacity = INHERIT_BUTTON_OPACITY;
    private float buttonStrokeScale = DEFAULT_BUTTON_STROKE_SCALE;
    // Null is reserved for buttons loaded from profiles that predate general
    // look-through. Those buttons retain their legacy shooter-only setting.
    private Boolean lookThrough = DEFAULT_LOOK_THROUGH;
    private boolean shooterLookThrough = true;

    public ControlElement(InputControlsView inputControlsView) {
        this.inputControlsView = inputControlsView;
    }

    private static Object[] createBindingSources(int count) {
        Object[] sources = new Object[count];
        for (int i = 0; i < count; i++) sources[i] = new Object();
        return sources;
    }

    private void reset() {
        setBinding(Binding.NONE);
        scroller = null;
        lookThrough = DEFAULT_LOOK_THROUGH;

        if (type == Type.STICK) {
            bindings[0] = BindingCombo.of(Binding.GAMEPAD_LEFT_THUMB_UP);
            bindings[1] = BindingCombo.of(Binding.GAMEPAD_LEFT_THUMB_RIGHT);
            bindings[2] = BindingCombo.of(Binding.GAMEPAD_LEFT_THUMB_DOWN);
            bindings[3] = BindingCombo.of(Binding.GAMEPAD_LEFT_THUMB_LEFT);
        }
        else if (type == Type.D_PAD) {
            bindings[0] = BindingCombo.of(Binding.GAMEPAD_DPAD_UP);
            bindings[1] = BindingCombo.of(Binding.GAMEPAD_DPAD_RIGHT);
            bindings[2] = BindingCombo.of(Binding.GAMEPAD_DPAD_DOWN);
            bindings[3] = BindingCombo.of(Binding.GAMEPAD_DPAD_LEFT);
        }
        else if (type == Type.TRACKPAD) {
            bindings[0] = BindingCombo.of(Binding.MOUSE_MOVE_UP);
            bindings[1] = BindingCombo.of(Binding.MOUSE_MOVE_RIGHT);
            bindings[2] = BindingCombo.of(Binding.MOUSE_MOVE_DOWN);
            bindings[3] = BindingCombo.of(Binding.MOUSE_MOVE_LEFT);
        }
        else if (type == Type.RANGE_BUTTON) {
            scroller = new RangeScroller(inputControlsView, this);
        }
        else if (type == Type.SHOOTER_MODE) {
            shape = Shape.CIRCLE;
            iconId = 7;
            shooterMovementType = "wasd";
            shooterLookType = "mouse";
            shooterLookSensitivity = 1.0f;
            shooterJoystickSize = 1.0f;
        }
        else if (type == Type.PARTY_MONITOR || type == Type.ENEMY_MONITOR) {
            shape = Shape.ROUND_RECT;
        }

        text = "";
        if (type != Type.SHOOTER_MODE) iconId = 0;
        range = null;
        boundingBoxNeedsUpdate = true;
    }

    public ControlLayer getControlLayer() {
        return type == Type.MODE_SHIFT ? ControlLayer.SHARED : controlLayers.iterator().next();
    }

    public void setControlLayer(ControlLayer layer) {
        setControlLayers(layer != null ? EnumSet.of(layer) : null);
    }

    public Set<ControlLayer> getControlLayers() {
        return type == Type.MODE_SHIFT
                ? Collections.singleton(ControlLayer.SHARED)
                : Collections.unmodifiableSet(EnumSet.copyOf(controlLayers));
    }

    public void setControlLayers(Set<ControlLayer> layers) {
        EnumSet<ControlLayer> normalized = ControlLayer.normalize(layers);
        controlLayers.clear();
        controlLayers.addAll(normalized);
    }

    public boolean isVisibleOnLayer(ControlLayer layer) {
        if (layer == null) return false;
        if (type == Type.MODE_SHIFT || controlLayers.contains(ControlLayer.SHARED)) return true;
        return controlLayers.contains(layer);
    }

    public ControlLayer getModeShiftTarget() {
        return modeShiftTarget;
    }

    public void setModeShiftTarget(ControlLayer target) {
        modeShiftTarget = (target != null && target != ControlLayer.SHARED && target != ControlLayer.BASE)
                ? target : ControlLayer.A;
    }

    private int partyMonitorLayout = app.gamenative.actionbar.PartyMonitorFace.LAYOUT_GRID_2X3;
    private boolean partyMonitorShowSelf = true;
    private int pressedPartyMemberIndex = 0;
    private BindingCombo pressedPartyBinding = BindingCombo.none();
    private int enemyMonitorLayout = app.gamenative.actionbar.EnemyMonitorFace.LAYOUT_GRID_2X4;
    private int enemyMonitorMaxCount = app.gamenative.actionbar.EnemyMonitorFace.DEFAULT_MAX_COUNT;
    private int pressedEnemyMonitorIndex = 0;

    public int getPartyMonitorLayout() {
        return partyMonitorLayout;
    }

    public void setPartyMonitorLayout(int layout) {
        partyMonitorLayout = (layout >= 0 && layout <= 2)
                ? layout : app.gamenative.actionbar.PartyMonitorFace.LAYOUT_GRID_2X3;
        boundingBoxNeedsUpdate = true;
    }

    public boolean isPartyMonitorShowSelf() {
        return partyMonitorShowSelf;
    }

    public void setPartyMonitorShowSelf(boolean showSelf) {
        partyMonitorShowSelf = showSelf;
        boundingBoxNeedsUpdate = true;
    }

    public int getEnemyMonitorLayout() {
        return enemyMonitorLayout;
    }

    public void setEnemyMonitorLayout(int layout) {
        enemyMonitorLayout = app.gamenative.actionbar.EnemyMonitorFace.clampLayout(layout);
        boundingBoxNeedsUpdate = true;
    }

    public int getEnemyMonitorMaxCount() {
        return enemyMonitorMaxCount;
    }

    public void setEnemyMonitorMaxCount(int maxCount) {
        enemyMonitorMaxCount = app.gamenative.actionbar.EnemyMonitorFace.clampMaxCount(maxCount);
        boundingBoxNeedsUpdate = true;
    }

    public int getCurrentPointerId() {
        if (type == Type.MOUSE_WHEEL && notebook != null) return notebook.wheelPointer();
        return currentPointerId;
    }

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
        reset();
    }

    public void setTypeWithoutReset(Type type) {
        this.type = type;
        if (type == Type.RANGE_BUTTON && scroller == null) {
            scroller = new RangeScroller(inputControlsView, this);
        }
        boundingBoxNeedsUpdate = true;
    }

    public int getBindingCount() {
        return bindings.length;
    }

    public void setBindingCount(int bindingCount) {
        bindings = new BindingCombo[bindingCount];
        bindingSources = createBindingSources(bindingCount);
        setBinding(Binding.NONE);
        states = new boolean[bindingCount];
        gamepadAxisActive = new boolean[bindingCount];
        boundingBoxNeedsUpdate = true;
    }

    public Shape getShape() {
        return shape;
    }

    public void setShape(Shape shape) {
        this.shape = shape;
        boundingBoxNeedsUpdate = true;
    }

    public Range getRange() {
        return range != null ? range : Range.FROM_A_TO_Z;
    }

    public void setRange(Range range) {
        this.range = range;
    }

    public byte getOrientation() {
        return orientation;
    }

    public void setOrientation(byte orientation) {
        this.orientation = orientation;
        boundingBoxNeedsUpdate = true;
    }

    public boolean isToggleSwitch() {
        return toggleSwitch;
    }

    public void setToggleSwitch(boolean toggleSwitch) {
        this.toggleSwitch = toggleSwitch;
    }

    public boolean isScrollLocked() {
        return scrollLocked;
    }

    public void setScrollLocked(boolean scrollLocked) {
        this.scrollLocked = scrollLocked;
    }

    public Binding getBindingAt(int index) {
        return getBindingComboAt(index).getPrimaryBinding();
    }

    public BindingCombo getBindingComboAt(int index) {
        return index < bindings.length ? bindings[index] : BindingCombo.none();
    }

    public void setBindingAt(int index, Binding binding) {
        setBindingComboAt(index, BindingCombo.of(binding));
    }

    public void setBindingComboAt(int index, BindingCombo binding) {
        if (index >= bindings.length) {
            int oldLength = bindings.length;
            bindings = Arrays.copyOf(bindings, index+1);
            Arrays.fill(bindings, oldLength, bindings.length, BindingCombo.none());
            bindingSources = Arrays.copyOf(bindingSources, bindings.length);
            for (int i = oldLength; i < bindingSources.length; i++) bindingSources[i] = new Object();
            states = new boolean[bindings.length];
            gamepadAxisActive = new boolean[bindings.length];
            boundingBoxNeedsUpdate = true;
        }
        bindings[index] = binding != null ? binding : BindingCombo.none();
    }

    public void setBinding(Binding binding) {
        Arrays.fill(bindings, BindingCombo.of(binding));
    }

    private void handleBindingInputEvent(int index, boolean isActionDown) {
        if (usesActionBar()) {
            if (index != 0) return;
            if (isActionDown) pressedActionBarKey = app.gamenative.actionbar.ActionBarSync.binding(actionBarSlot);
            inputControlsView.handleInputEvent(pressedActionBarKey, isActionDown, 0f, bindingSources[0]);
            if (!isActionDown) pressedActionBarKey = BindingCombo.none();
            return;
        }
        BindingCombo bindingCombo = getBindingComboAt(index);
        if (bindingCombo.isSingleBinding()) {
            Binding binding = bindingCombo.getPrimaryBinding();
            if (binding == Binding.GYRO_MODIFIER) {
                inputControlsView.handleInputEvent(binding, isActionDown, 0f, bindingSources[index]);
            }
            else inputControlsView.handleInputEvent(binding, isActionDown);
        }
        else if (bindingCombo.isSequence() || bindingCombo.contains(Binding.GYRO_MODIFIER)) {
            inputControlsView.handleInputEvent(bindingCombo, isActionDown, 0f, bindingSources[index]);
        }
        else inputControlsView.handleInputEvent(bindingCombo, isActionDown);
    }

    private void handleBindingInputEvent(int index, boolean isActionDown, float offset) {
        BindingCombo bindingCombo = getBindingComboAt(index);
        if (bindingCombo.isSingleBinding()) {
            Binding binding = bindingCombo.getPrimaryBinding();
            if (binding == Binding.GYRO_MODIFIER) {
                inputControlsView.handleInputEvent(binding, isActionDown, offset, bindingSources[index]);
            }
            else inputControlsView.handleInputEvent(binding, isActionDown, offset);
        }
        else if (bindingCombo.isSequence() || bindingCombo.contains(Binding.GYRO_MODIFIER)) {
            inputControlsView.handleInputEvent(bindingCombo, isActionDown, offset, bindingSources[index]);
        }
        else inputControlsView.handleInputEvent(bindingCombo, isActionDown, offset);
    }

    private void handleSimultaneousBindingMembers(
            int bindingIndex,
            Binding excludedBinding,
            boolean isActionDown,
            float offset) {
        BindingCombo bindingCombo = getBindingComboAt(bindingIndex);
        List<Binding> comboBindings = bindingCombo.getBindings();
        if (isActionDown) {
            for (Binding binding : comboBindings) {
                if (binding != excludedBinding) {
                    if (binding == Binding.GYRO_MODIFIER) {
                        inputControlsView.handleInputEvent(binding, true, offset, bindingSources[bindingIndex]);
                    }
                    else inputControlsView.handleInputEvent(binding, true, offset);
                }
            }
        }
        else {
            for (int i = comboBindings.size() - 1; i >= 0; i--) {
                Binding binding = comboBindings.get(i);
                if (binding != excludedBinding) {
                    if (binding == Binding.GYRO_MODIFIER) {
                        inputControlsView.handleInputEvent(binding, false, offset, bindingSources[bindingIndex]);
                    }
                    else inputControlsView.handleInputEvent(binding, false, offset);
                }
            }
        }
    }

    private Binding findMouseMoveBinding(BindingCombo bindingCombo) {
        for (Binding binding : bindingCombo.getBindings()) {
            if (binding.isMouseMove()) return binding;
        }
        return Binding.NONE;
    }

    private Binding findGamepadAxisBinding(BindingCombo bindingCombo) {
        for (Binding binding : bindingCombo.getBindings()) {
            if (binding.isGamepadAxis()) return binding;
        }
        return Binding.NONE;
    }

    public String getShooterMovementType() {
        return shooterMovementType;
    }

    public void setShooterMovementType(String shooterMovementType) {
        this.shooterMovementType = shooterMovementType != null ? shooterMovementType : "wasd";
    }

    public String getShooterLookType() {
        return shooterLookType;
    }

    public void setShooterLookType(String shooterLookType) {
        this.shooterLookType = shooterLookType != null ? shooterLookType : "mouse";
    }

    public float getShooterLookSensitivity() {
        return shooterLookSensitivity;
    }

    public void setShooterLookSensitivity(float shooterLookSensitivity) {
        this.shooterLookSensitivity = shooterLookSensitivity;
    }

    public float getShooterJoystickSize() {
        return shooterJoystickSize;
    }

    public void setShooterJoystickSize(float shooterJoystickSize) {
        this.shooterJoystickSize = shooterJoystickSize;
    }

    public int getButtonColor() {
        return buttonColor;
    }

    public void setButtonColor(int buttonColor) {
        this.buttonColor = buttonColor & 0x00ffffff;
    }

    public int getButtonFillColor() {
        return buttonFillColor;
    }

    public void setButtonFillColor(int buttonFillColor) {
        this.buttonFillColor = buttonFillColor < 0 ? DEFAULT_BUTTON_FILL_COLOR : (buttonFillColor & 0x00ffffff);
    }

    public int getButtonActiveColor() {
        return buttonActiveColor;
    }

    public void setButtonActiveColor(int buttonActiveColor) {
        setButtonActiveColor(buttonActiveColor, true);
    }

    public void setButtonActiveColor(int buttonActiveColor, boolean custom) {
        this.buttonActiveColor = buttonActiveColor & 0x00ffffff;
        this.buttonActiveColorCustom = custom;
    }

    public boolean hasCustomButtonActiveColor() {
        return buttonActiveColorCustom;
    }

    public float getButtonOpacity() {
        return buttonOpacity;
    }

    public void setButtonOpacity(float buttonOpacity) {
        if (buttonOpacity < 0) {
            this.buttonOpacity = INHERIT_BUTTON_OPACITY;
        }
        else {
            this.buttonOpacity = Mathf.clamp(buttonOpacity, 0.0f, 1.0f);
        }
    }

    public float getButtonStrokeScale() {
        return buttonStrokeScale;
    }

    public void setButtonStrokeScale(float buttonStrokeScale) {
        this.buttonStrokeScale = Mathf.clamp(buttonStrokeScale, 0.5f, 2.0f);
    }

    public boolean isLookThrough() {
        return Boolean.TRUE.equals(lookThrough) && !isRadialMenuButton();
    }

    public Boolean getLookThroughSetting() {
        return lookThrough;
    }

    public void setLookThroughSetting(Boolean lookThrough) {
        this.lookThrough = lookThrough;
    }

    public boolean isShooterLookThrough() {
        return !isRadialMenuButton() && (lookThrough != null ? lookThrough : shooterLookThrough);
    }

    public void setShooterLookThrough(boolean shooterLookThrough) {
        this.shooterLookThrough = shooterLookThrough;
    }

    public boolean getShooterLookThroughSetting() {
        return shooterLookThrough;
    }

    /** Copies saved settings into a new control with independent pointer and binding state. */
    public ControlElement copyForView(InputControlsView view) {
        ControlElement copy = new ControlElement(view);
        copy.parentCanvasId = parentCanvasId;
        copy.layoutMenuId = layoutMenuId;
        copy.setMenuSize(menuWidthPercent, menuHeightPercent);
        copy.canvasX = canvasX;
        copy.canvasY = canvasY;
        copy.setType(type);
        copy.setControlLayers(controlLayers);
        copy.setModeShiftTarget(modeShiftTarget);
        copy.setShape(shape);
        copy.setX(getX());
        copy.setY(getY());
        copy.setScale(scale);
        copy.setText(text);
        copy.setIconId(iconId);
        copy.setWowIconKey(wowIconKey);
        copy.setActionBarSlot(actionBarSlot);
        copy.setActivateOnRelease(activateOnRelease);
        copy.setAutoRepeatEnabled(autoRepeatEnabled);
        copy.setAutoRepeatLockMode(autoRepeatLockMode);
        copy.setAutoRepeatIntervalMs(autoRepeatIntervalMs);
        copy.setShowIconLabel(showIconLabel);
        copy.setIconLabelScale(iconLabelScale);
        copy.setTouchpadSensitivity(touchpadSensitivity);
        copy.setStickDeadzones(stickDeadzoneX, stickDeadzoneY);
        copy.setStickSensitivity(stickSensitivityX, stickSensitivityY);
        copy.setToggleSwitch(toggleSwitch);
        copy.copyButtonAppearanceFrom(this);
        copy.setRadialMenuId(radialMenuId);
        if (type == Type.RANGE_BUTTON) {
            copy.setRange(range);
            copy.setOrientation(orientation);
            copy.setScrollLocked(scrollLocked);
        }
        copy.setBindingCount(bindings.length);
        for (int i = 0; i < bindings.length; i++) copy.setBindingComboAt(i, bindings[i]);
        copy.setShooterMovementType(shooterMovementType);
        copy.setShooterLookType(shooterLookType);
        copy.setShooterLookSensitivity(shooterLookSensitivity);
        copy.setShooterJoystickSize(shooterJoystickSize);
        copy.setPartyMonitorLayout(partyMonitorLayout);
        copy.setPartyMonitorShowSelf(partyMonitorShowSelf);
        copy.setEnemyMonitorLayout(enemyMonitorLayout);
        copy.setEnemyMonitorMaxCount(enemyMonitorMaxCount);
        return copy;
    }

    public void copyButtonAppearanceFrom(ControlElement element) {
        buttonColor = element.buttonColor;
        buttonFillColor = element.buttonFillColor;
        buttonActiveColor = element.buttonActiveColor;
        buttonActiveColorCustom = element.buttonActiveColorCustom;
        buttonOpacity = element.buttonOpacity;
        buttonStrokeScale = element.buttonStrokeScale;
        lookThrough = element.lookThrough;
        shooterLookThrough = element.shooterLookThrough;
    }

    public float getEffectiveButtonOpacity(float fallbackOpacity) {
        return buttonOpacity >= 0 ? buttonOpacity : fallbackOpacity;
    }

    public static int parseRgbColor(Object value, int fallbackColor) {
        if (value instanceof Number) return ((Number)value).intValue() & 0x00ffffff;
        if (value instanceof String) {
            String hex = ((String)value).trim();
            if (hex.startsWith("#")) hex = hex.substring(1);
            if (hex.length() == 8) hex = hex.substring(2);
            if (hex.length() == 6) {
                try {
                    return (int)Long.parseLong(hex, 16) & 0x00ffffff;
                }
                catch (NumberFormatException ignored) {
                }
            }
        }
        return fallbackColor;
    }

    public static String formatRgbColor(int color) {
        return String.format(Locale.US, "#%06X", color & 0x00ffffff);
    }

    public float getScale() {
        return scale;
    }

    public void setScale(float scale) {
        this.scale = scale;
        boundingBoxNeedsUpdate = true;
    }

    public short getX() {
        return x;
    }

    public void setX(int x) {
        this.x = (short)x;
        boundingBoxNeedsUpdate = true;
    }

    public short getY() {
        return y;
    }

    public void setY(int y) {
        this.y = (short)y;
        boundingBoxNeedsUpdate = true;
    }

    public boolean isSelected() {
        return selected;
    }

    public void setSelected(boolean selected) {
        this.selected = selected;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text != null ? text : "";
    }

    public byte getIconId() {
        return iconId;
    }

    public void setIconId(int iconId) {
        this.iconId = (byte)iconId;
    }

    public Rect getBoundingBox() {
        if (boundingBoxNeedsUpdate) computeBoundingBox();
        return boundingBox;
    }

    private Rect computeBoundingBox() {
        int snappingSize = inputControlsView.getSnappingSize();
        int halfWidth = 0;
        int halfHeight = 0;

        switch (type) {
            case MODE_SHIFT:
            case BUTTON:
                switch (shape) {
                    case RECT:
                    case ROUND_RECT:
                        halfWidth = snappingSize * 4;
                        halfHeight = snappingSize * 2;
                        break;
                    case SQUARE:
                        halfWidth = (int)(snappingSize * 2.5f);
                        halfHeight = (int)(snappingSize * 2.5f);
                        break;
                    case CIRCLE:
                        halfWidth = snappingSize * 3;
                        halfHeight = snappingSize * 3;
                        break;
                }
                break;
            case D_PAD: {
                halfWidth = snappingSize * 7;
                halfHeight = snappingSize * 7;
                break;
            }
            case MOUSE_WHEEL:
                halfWidth = snappingSize * 3;
                halfHeight = snappingSize * 6;
                break;
            case NOTEBOOK_TOUCHPAD:
                halfWidth = snappingSize * 12;
                halfHeight = snappingSize * 8;
                break;
            case TRACKPAD:
            case STICK: {
                halfWidth = snappingSize * 6;
                halfHeight = snappingSize * 6;
                break;
            }
            case RANGE_BUTTON: {
                halfWidth = snappingSize * ((bindings.length * 4) / 2);
                halfHeight = snappingSize * 2;

                if (orientation == 1) {
                    int tmp = halfWidth;
                    halfWidth = halfHeight;
                    halfHeight = tmp;
                }
                break;
            }
            case SHOOTER_MODE: {
                halfWidth = snappingSize * 3;
                halfHeight = snappingSize * 3;
                break;
            }
            case PARTY_MONITOR: {
                int[] half = app.gamenative.actionbar.PartyMonitorFace.halfSize(partyMonitorLayout, partyMonitorShowSelf, snappingSize);
                halfWidth = half[0];
                halfHeight = half[1];
                break;
            }
            case ENEMY_MONITOR: {
                int[] half = app.gamenative.actionbar.EnemyMonitorFace.halfSize(enemyMonitorLayout, enemyMonitorMaxCount, snappingSize);
                halfWidth = half[0];
                halfHeight = half[1];
                break;
            }
        }

        halfWidth *= scale;
        halfHeight *= scale;
        boundingBox.set(x - halfWidth, y - halfHeight, x + halfWidth, y + halfHeight);
        boundingBoxNeedsUpdate = false;
        return boundingBox;
    }

    private String getDisplayText() {
        if (text != null && !text.isEmpty()) {
            return text;
        }
        else if (usesActionBar()) return String.valueOf(actionBarSlot > 96 ? actionBarSlot - 96 : (actionBarSlot - 1) % 12 + 1);
        else if (type == Type.MODE_SHIFT) return modeShiftTarget.name();
        else if (isRadialMenuButton() && inputControlsView.getProfile() != null) {
            RadialMenu menu = inputControlsView.getProfile().getRadialMenu(radialMenuId);
            return menu != null ? menu.getName() : "—";
        }
        else {
            BindingCombo bindingCombo = getBindingComboAt(0);
            Binding binding = bindingCombo.getPrimaryBinding();
            if (bindingCombo.isSingleBinding() && (binding.isTargetNameplateClick() || binding.isNavigationAutoRun() || binding.isCombatAssist())) return binding.shortLabel();
            String text = bindingCombo.toString().replace("NUMPAD ", "NP").replace("BUTTON ", "").replace("SHOW KEYBOARD", "KEY");
            if (text.length() > 7) {
                String[] parts = text.split(" ");
                StringBuilder sb = new StringBuilder();
                for (String part : parts) {
                    if (part.isEmpty() || part.equals("+") || part.equals("->")) continue;
                    sb.append(part.charAt(0));
                }
                return (binding.isMouse() ? "M" : "")+ sb;
            }
            else return text;
        }
    }

    private static float getTextSizeForWidth(Paint paint, String text, float desiredWidth) {
        final byte testTextSize = 48;
        paint.setTextSize(testTextSize);
        return testTextSize * desiredWidth / paint.measureText(text);
    }

    private static String getRangeTextForIndex(Range range, int index) {
        String text = "";
        switch (range) {
            case FROM_A_TO_Z:
                text = String.valueOf((char)(65 + index));
                break;
            case FROM_0_TO_9:
                text = String.valueOf((index + 1) % 10);
                break;
            case FROM_F1_TO_F12:
                text = "F"+(index + 1);
                break;
            case FROM_NP0_TO_NP9:
                text = "NP"+((index + 1) % 10);
                break;
        }
        return text;
    }

    private int getAppearanceDrawColor(boolean active) {
        int rgb = active ? buttonActiveColor : buttonColor;
        int alpha = (int)(getEffectiveButtonOpacity(inputControlsView.getOverlayOpacity()) * 255);
        return ColorUtils.setAlphaComponent(0xff000000 | rgb, alpha);
    }

    private int getEditorSelectionDrawColor() {
        int rgb = buttonActiveColorCustom ? buttonActiveColor : inputControlsView.getSecondaryColor();
        int alpha = (int)(getEffectiveButtonOpacity(inputControlsView.getOverlayOpacity()) * 255);
        return ColorUtils.setAlphaComponent(0xff000000 | (rgb & 0x00ffffff), alpha);
    }

    private int getRuntimeSelectedDrawColor() {
        if (buttonActiveColorCustom) return getAppearanceDrawColor(true);
        int alpha = (int)(getEffectiveButtonOpacity(inputControlsView.getOverlayOpacity()) * 255);
        return ColorUtils.setAlphaComponent(inputControlsView.getSecondaryColor(), alpha);
    }

    private static void setDPadDirectionPath(Path path, byte direction, Rect boundingBox, float cx, float cy, float offsetX, float offsetY, float start) {
        path.reset();
        switch (direction) {
            case 0:
                path.moveTo(cx, cy - start);
                path.lineTo(cx - offsetX, cy - offsetY);
                path.lineTo(cx - offsetX, boundingBox.top);
                path.lineTo(cx + offsetX, boundingBox.top);
                path.lineTo(cx + offsetX, cy - offsetY);
                break;
            case 1:
                path.moveTo(cx + start, cy);
                path.lineTo(cx + offsetY, cy - offsetX);
                path.lineTo(boundingBox.right, cy - offsetX);
                path.lineTo(boundingBox.right, cy + offsetX);
                path.lineTo(cx + offsetY, cy + offsetX);
                break;
            case 2:
                path.moveTo(cx, cy + start);
                path.lineTo(cx - offsetX, cy + offsetY);
                path.lineTo(cx - offsetX, boundingBox.bottom);
                path.lineTo(cx + offsetX, boundingBox.bottom);
                path.lineTo(cx + offsetX, cy + offsetY);
                break;
            case 3:
                path.moveTo(cx - start, cy);
                path.lineTo(cx - offsetY, cy - offsetX);
                path.lineTo(boundingBox.left, cy - offsetX);
                path.lineTo(boundingBox.left, cy + offsetX);
                path.lineTo(cx - offsetY, cy + offsetX);
                break;
        }
        path.close();
    }

    private static void setHorizontalRangeSegmentPath(Path path, Rect boundingBox, float segmentLeft, float segmentRight, float radius) {
        float left = Math.max(segmentLeft, boundingBox.left);
        float right = Math.min(segmentRight, boundingBox.right);
        float top = boundingBox.top;
        float bottom = boundingBox.bottom;
        float width = Math.max(0.0f, right - left);
        float leftRadius = segmentLeft <= boundingBox.left ? Math.min(radius, width * 0.5f) : 0.0f;
        float rightRadius = segmentRight >= boundingBox.right ? Math.min(radius, width * 0.5f) : 0.0f;

        path.reset();
        path.moveTo(left + leftRadius, top);
        path.lineTo(right - rightRadius, top);
        if (rightRadius > 0.0f) {
            path.quadTo(right, top, right, top + rightRadius);
            path.lineTo(right, bottom - rightRadius);
            path.quadTo(right, bottom, right - rightRadius, bottom);
        }
        else {
            path.lineTo(right, bottom);
        }
        path.lineTo(left + leftRadius, bottom);
        if (leftRadius > 0.0f) {
            path.quadTo(left, bottom, left, bottom - leftRadius);
            path.lineTo(left, top + leftRadius);
            path.quadTo(left, top, left + leftRadius, top);
        }
        else {
            path.lineTo(left, top);
        }
        path.close();
    }

    private static void setVerticalRangeSegmentPath(Path path, Rect boundingBox, float segmentTop, float segmentBottom, float radius) {
        float left = boundingBox.left;
        float right = boundingBox.right;
        float top = Math.max(segmentTop, boundingBox.top);
        float bottom = Math.min(segmentBottom, boundingBox.bottom);
        float height = Math.max(0.0f, bottom - top);
        float topRadius = segmentTop <= boundingBox.top ? Math.min(radius, height * 0.5f) : 0.0f;
        float bottomRadius = segmentBottom >= boundingBox.bottom ? Math.min(radius, height * 0.5f) : 0.0f;

        path.reset();
        path.moveTo(left + topRadius, top);
        path.lineTo(right - topRadius, top);
        if (topRadius > 0.0f) {
            path.quadTo(right, top, right, top + topRadius);
        }
        else {
            path.lineTo(right, top);
        }
        path.lineTo(right, bottom - bottomRadius);
        if (bottomRadius > 0.0f) {
            path.quadTo(right, bottom, right - bottomRadius, bottom);
            path.lineTo(left + bottomRadius, bottom);
            path.quadTo(left, bottom, left, bottom - bottomRadius);
        }
        else {
            path.lineTo(right, bottom);
            path.lineTo(left, bottom);
        }
        path.lineTo(left, top + topRadius);
        if (topRadius > 0.0f) {
            path.quadTo(left, top, left + topRadius, top);
        }
        else {
            path.lineTo(left, top);
        }
        path.close();
    }

    private static void setHorizontalRangeOutlinePath(Path path, Rect boundingBox, float radius, float skipLeft, float skipRight) {
        float left = boundingBox.left;
        float top = boundingBox.top;
        float right = boundingBox.right;
        float bottom = boundingBox.bottom;

        path.reset();
        if (skipLeft > left) {
            float stop = Math.min(skipLeft, right);
            path.moveTo(left + radius, top);
            path.lineTo(Math.max(left + radius, stop), top);
            path.moveTo(left + radius, bottom);
            path.lineTo(Math.max(left + radius, stop), bottom);
            path.moveTo(left + radius, top);
            path.quadTo(left, top, left, top + radius);
            path.lineTo(left, bottom - radius);
            path.quadTo(left, bottom, left + radius, bottom);
        }

        if (skipRight < right) {
            float start = Math.max(skipRight, left);
            path.moveTo(Math.min(right - radius, start), top);
            path.lineTo(right - radius, top);
            path.quadTo(right, top, right, top + radius);
            path.lineTo(right, bottom - radius);
            path.quadTo(right, bottom, right - radius, bottom);
            path.moveTo(Math.min(right - radius, start), bottom);
            path.lineTo(right - radius, bottom);
        }
    }

    private static void setVerticalRangeOutlinePath(Path path, Rect boundingBox, float radius, float skipTop, float skipBottom) {
        float left = boundingBox.left;
        float top = boundingBox.top;
        float right = boundingBox.right;
        float bottom = boundingBox.bottom;

        path.reset();
        if (skipTop > top) {
            float stop = Math.min(skipTop, bottom);
            path.moveTo(left + radius, top);
            path.lineTo(right - radius, top);
            path.quadTo(right, top, right, top + radius);
            path.moveTo(left + radius, top);
            path.quadTo(left, top, left, top + radius);
            path.lineTo(left, Math.max(top + radius, stop));
            path.moveTo(right, top + radius);
            path.lineTo(right, Math.max(top + radius, stop));
        }

        if (skipBottom < bottom) {
            float start = Math.max(skipBottom, top);
            path.moveTo(left, Math.min(bottom - radius, start));
            path.lineTo(left, bottom - radius);
            path.quadTo(left, bottom, left + radius, bottom);
            path.lineTo(right - radius, bottom);
            path.quadTo(right, bottom, right, bottom - radius);
            path.moveTo(right, Math.min(bottom - radius, start));
            path.lineTo(right, bottom - radius);
        }
    }

    private static final class PressedIcon {
        static final ColorMatrixColorFilter FILTER = new ColorMatrixColorFilter(new float[]{
                    -1, 0, 0, 0, 255,
                    0, -1, 0, 0, 255,
                    0, 0, -1, 0, 255,
                    0, 0, 0, 1, 0
            });
    }

    public void draw(Canvas canvas) {
        int snappingSize = inputControlsView.getSnappingSize();
        Paint paint = inputControlsView.getPaint();
        boolean showGyroState = !inputControlsView.isEditMode()
                && inputControlsView.isGyroEnabled() && isGyroModifierControl();
        boolean gyroActive = showGyroState && inputControlsView.isGyroActive();
        boolean active = (type == Type.MOUSE_WHEEL && getCurrentPointerId() >= 0) || selected || (type == Type.MODE_SHIFT && inputControlsView.isModeShiftHeld(this)) || (showGyroState ? (gyroActive || currentPointerId != -1) : currentPointerId != -1);
        boolean editSelected = selected && inputControlsView.isEditMode();
        int normalColor = getAppearanceDrawColor(false);
        int activeColor = editSelected ? getEditorSelectionDrawColor() : getAppearanceDrawColor(true);
        boolean runtimeSelected = (selected || gyroActive) && !editSelected;
        if (runtimeSelected) activeColor = getRuntimeSelectedDrawColor();
        int primaryColor = active ? activeColor : normalColor;
        int contentColor = runtimeSelected && !buttonActiveColorCustom ? normalColor : primaryColor;

        boolean pressedFace = !inputControlsView.isEditMode() &&
                (currentPointerId >= 0 || (type == Type.MODE_SHIFT && inputControlsView.isModeShiftHeld(this)));
        if (pressedFace && (type == Type.BUTTON || type == Type.MODE_SHIFT || type == Type.SHOOTER_MODE)) {
            contentColor = primaryColor ^ 0x00ffffff;
        }

        paint.setColor(primaryColor);
        paint.setStyle(Paint.Style.STROKE);
        float strokeWidth = snappingSize * 0.25f * buttonStrokeScale;
        paint.setStrokeWidth(strokeWidth);
        Rect boundingBox = getBoundingBox();

        switch (type) {
            case MODE_SHIFT:
            case BUTTON: {
                if (pressedFace) paint.setStyle(Paint.Style.FILL_AND_STROKE);
                float cx = boundingBox.centerX();
                float cy = boundingBox.centerY();

                if (!usesActionBar() || inputControlsView.isEditMode()) {
                    if (buttonFillColor != DEFAULT_BUTTON_FILL_COLOR && !pressedFace) {
                        int fillAlpha = (int)(getEffectiveButtonOpacity(inputControlsView.getOverlayOpacity()) * 180);
                        int savedStyle = paint.getStyle() == Paint.Style.FILL_AND_STROKE ? 2
                                : paint.getStyle() == Paint.Style.FILL ? 1 : 0;
                        int savedColor = paint.getColor();
                        paint.setStyle(Paint.Style.FILL);
                        paint.setColor(ColorUtils.setAlphaComponent(0xff000000 | buttonFillColor, fillAlpha));
                        switch (shape) {
                            case CIRCLE:
                                canvas.drawCircle(cx, cy, boundingBox.width() * 0.5f, paint);
                                break;
                            case RECT:
                                canvas.drawRect(boundingBox, paint);
                                break;
                            case ROUND_RECT: {
                                float radius = boundingBox.height() * 0.5f;
                                canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                                break;
                            }
                            case SQUARE: {
                                float radius = snappingSize * 0.75f * scale;
                                canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                                break;
                            }
                        }
                        paint.setColor(savedColor);
                        paint.setStyle(savedStyle == 2 ? Paint.Style.FILL_AND_STROKE
                                : savedStyle == 1 ? Paint.Style.FILL : Paint.Style.STROKE);
                    }
                    switch (shape) {
                        case CIRCLE:
                            canvas.drawCircle(cx, cy, boundingBox.width() * 0.5f, paint);
                            break;
                        case RECT:
                            canvas.drawRect(boundingBox, paint);
                            break;
                        case ROUND_RECT: {
                            float radius = boundingBox.height() * 0.5f;
                            canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                            break;
                        }
                        case SQUARE: {
                            float radius = snappingSize * 0.75f * scale;
                            canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                            break;
                        }
                    }
                }

                if (type == Type.BUTTON && autoRepeatLocked && !inputControlsView.isEditMode()) {
                    drawAutoRepeatGlow(canvas, paint, boundingBox, strokeWidth);
                }

                if (usesActionBar()) {
                    float side = Math.min(boundingBox.width(), boundingBox.height()) * .96f;
                    String cornerLabel = showIconLabel ? getDisplayText() : null;
                    app.gamenative.actionbar.ActionBarFace.draw(
                            inputControlsView, canvas, actionBarSlot, cx, cy, side,
                            normalColor >>> 24, pressedFace, cornerLabel, iconLabelScale);
                    break;
                }
                Bitmap wowIcon = wowIconKey.isEmpty() ? null
                        : app.gamenative.input.WowButtonIcons.bitmap(inputControlsView.getContext(), wowIconKey);
                if (showIconLabel && (wowIcon != null || iconId > 0) && !getDisplayText().isEmpty()) {
                    float width = boundingBox.width() * (shape == Shape.CIRCLE ? .84f : .92f);
                    float side = Math.min(width * .4f, boundingBox.height() * .6f);
                    float gap = width * .04f;
                    String label = getDisplayText();
                    float available = width - side - gap;
                    paint.setTextSize(Math.min(getTextSizeForWidth(paint, label, available), snappingSize * 2 * scale * iconLabelScale));
                    float labelWidth = paint.measureText(label);
                    float left = cx - (side + gap + labelWidth) * .5f;
                    if (wowIcon != null) {
                        wowIconBounds.set(Math.round(left), Math.round(cy - side / 2), Math.round(left + side), Math.round(cy + side / 2));
                        paint.setColor(contentColor | 0x00ffffff);
                        if (pressedFace) paint.setColorFilter(PressedIcon.FILTER);
                        canvas.drawBitmap(wowIcon, null, wowIconBounds, paint);
                        paint.setColorFilter(null);
                    } else {
                        drawIcon(canvas, left + side / 2, cy, (int)side, (int)side, iconId, contentColor);
                    }
                    paint.setColor(contentColor);
                    paint.setTextAlign(Paint.Align.LEFT);
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawText(label, left + side + gap, cy - (paint.ascent() + paint.descent()) / 2, paint);
                } else if (wowIcon != null) {
                    float ratio = shape == Shape.CIRCLE ? 0.68f : 0.80f;
                    int half = Math.round(Math.min(boundingBox.width(), boundingBox.height()) * ratio * 0.5f);
                    wowIconBounds.set((int)cx - half, (int)cy - half, (int)cx + half, (int)cy + half);
                    paint.setColor(contentColor | 0x00ffffff);
                    if (pressedFace) paint.setColorFilter(PressedIcon.FILTER);
                    canvas.drawBitmap(wowIcon, null, wowIconBounds, paint);
                    if (pressedFace) paint.setColorFilter(null);
                } else if (iconId > 0) {
                    drawIcon(canvas, cx, cy, boundingBox.width(), boundingBox.height(), iconId, contentColor);
                }
                else {
                    String text = getDisplayText();
                    paint.setTextSize(Math.min(getTextSizeForWidth(paint, text, boundingBox.width() - strokeWidth * 2), snappingSize * 2 * scale));
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(contentColor);
                    canvas.drawText(text, x, (y - ((paint.descent() + paint.ascent()) * 0.5f)), paint);
                }
                break;
            }
            case D_PAD: {
                float cx = boundingBox.centerX();
                float cy = boundingBox.centerY();
                float offsetX = snappingSize * 2 * scale;
                float offsetY = snappingSize * 3 * scale;
                float start = snappingSize * scale;
                Path path = inputControlsView.getPath();

                for (byte i = 0; i < 4; i++) {
                    setDPadDirectionPath(path, i, boundingBox, cx, cy, offsetX, offsetY, start);
                    boolean directionActive = editSelected || states[i];

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(strokeWidth);
                    paint.setColor(directionActive ? activeColor : normalColor);
                    canvas.drawPath(path, paint);
                }
                break;
            }
            case RANGE_BUTTON: {
                Range range = getRange();
                int oldColor = editSelected ? activeColor : normalColor;
                int activeRangeIndex = editSelected ? -1 : scroller.getActiveIndex();
                float radius = snappingSize * 0.75f * scale;
                float activeStrokeWidth = strokeWidth * 1.5f;
                float activeRadius = radius + (activeStrokeWidth - strokeWidth) * 0.5f;
                float elementSize = scroller.getElementSize();
                float minTextSize = snappingSize * 2 * scale;
                float scrollOffset = scroller.getScrollOffset();
                byte[] rangeIndex = scroller.getRangeIndex();
                Path path = inputControlsView.getPath();
                path.reset();
                paint.setColor(oldColor);
                paint.setStrokeWidth(strokeWidth);

                if (orientation == 0) {
                    float lineTop = boundingBox.top + strokeWidth * 0.5f;
                    float lineBottom = boundingBox.bottom - strokeWidth * 0.5f;
                    float startX = boundingBox.left;
                    boolean drawActiveSegmentOutline = false;
                    float activeSegmentLeft = 0;
                    float activeSegmentRight = 0;

                    canvas.save();
                    path.addRoundRect(startX, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, Path.Direction.CW);
                    canvas.clipPath(path);
                    startX -= scrollOffset % elementSize;

                    for (byte i = rangeIndex[0]; i < rangeIndex[1]; i++) {
                        int index = i % range.max;
                        float segmentLeft = startX;
                        float segmentRight = startX + elementSize;
                        boolean segmentActive = index == activeRangeIndex;
                        boolean segmentVisible = segmentLeft < boundingBox.right && segmentRight > boundingBox.left;

                        paint.setStyle(Paint.Style.STROKE);
                        int previousIndex = (index - 1 + range.max) % range.max;
                        boolean activeBoundary = index == activeRangeIndex || previousIndex == activeRangeIndex;
                        paint.setColor(activeBoundary ? activeColor : oldColor);
                        paint.setStrokeWidth(activeBoundary ? activeStrokeWidth : strokeWidth);

                        if (!activeBoundary && startX > boundingBox.left && startX < boundingBox.right) canvas.drawLine(startX, lineTop, startX, lineBottom, paint);
                        if (segmentActive && segmentVisible) {
                            drawActiveSegmentOutline = true;
                            activeSegmentLeft = segmentLeft;
                            activeSegmentRight = segmentRight;
                        }
                        paint.setStrokeWidth(strokeWidth);
                        String text = getRangeTextForIndex(range, index);

                        if (startX < boundingBox.right && startX + elementSize > boundingBox.left) {
                            paint.setStyle(Paint.Style.FILL);
                            paint.setColor(segmentActive ? activeColor : oldColor);
                            paint.setTextSize(Math.min(getTextSizeForWidth(paint, text, elementSize - strokeWidth * 2), minTextSize));
                            paint.setTextAlign(Paint.Align.CENTER);
                            canvas.drawText(text, startX + elementSize * 0.5f, (y - ((paint.descent() + paint.ascent()) * 0.5f)), paint);
                        }
                        startX += elementSize;
                    }

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(oldColor);
                    canvas.restore();

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(oldColor);
                    paint.setStrokeWidth(strokeWidth);
                    if (drawActiveSegmentOutline) {
                        setHorizontalRangeOutlinePath(path, boundingBox, radius, activeSegmentLeft, activeSegmentRight);
                        canvas.drawPath(path, paint);
                    }
                    else {
                        canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                    }

                    if (drawActiveSegmentOutline) {
                        setHorizontalRangeSegmentPath(path, boundingBox, activeSegmentLeft, activeSegmentRight, activeRadius);
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setColor(activeColor);
                        paint.setStrokeWidth(activeStrokeWidth);
                        canvas.drawPath(path, paint);
                        paint.setStrokeWidth(strokeWidth);
                    }
                }
                else {
                    float lineLeft = boundingBox.left + strokeWidth * 0.5f;
                    float lineRight = boundingBox.right - strokeWidth * 0.5f;
                    float startY = boundingBox.top;
                    boolean drawActiveSegmentOutline = false;
                    float activeSegmentTop = 0;
                    float activeSegmentBottom = 0;

                    canvas.save();
                    path.addRoundRect(boundingBox.left, startY, boundingBox.right, boundingBox.bottom, radius, radius, Path.Direction.CW);
                    canvas.clipPath(path);
                    startY -= scrollOffset % elementSize;

                    for (byte i = rangeIndex[0]; i < rangeIndex[1]; i++) {
                        int index = i % range.max;
                        float segmentTop = startY;
                        float segmentBottom = startY + elementSize;
                        boolean segmentActive = index == activeRangeIndex;
                        boolean segmentVisible = segmentTop < boundingBox.bottom && segmentBottom > boundingBox.top;

                        paint.setStyle(Paint.Style.STROKE);
                        int previousIndex = (index - 1 + range.max) % range.max;
                        boolean activeBoundary = index == activeRangeIndex || previousIndex == activeRangeIndex;
                        paint.setColor(activeBoundary ? activeColor : oldColor);
                        paint.setStrokeWidth(activeBoundary ? activeStrokeWidth : strokeWidth);

                        if (!activeBoundary && startY > boundingBox.top && startY < boundingBox.bottom) canvas.drawLine(lineLeft, startY, lineRight, startY, paint);
                        if (segmentActive && segmentVisible) {
                            drawActiveSegmentOutline = true;
                            activeSegmentTop = segmentTop;
                            activeSegmentBottom = segmentBottom;
                        }
                        paint.setStrokeWidth(strokeWidth);
                        String text = getRangeTextForIndex(range, index);

                        if (startY < boundingBox.bottom && startY + elementSize > boundingBox.top) {
                            paint.setStyle(Paint.Style.FILL);
                            paint.setColor(segmentActive ? activeColor : oldColor);
                            paint.setTextSize(Math.min(getTextSizeForWidth(paint, text, boundingBox.width() - strokeWidth * 2), minTextSize));
                            paint.setTextAlign(Paint.Align.CENTER);
                            canvas.drawText(text, x, startY + elementSize * 0.5f - ((paint.descent() + paint.ascent()) * 0.5f), paint);
                        }
                        startY += elementSize;
                    }

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(oldColor);
                    canvas.restore();

                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(oldColor);
                    paint.setStrokeWidth(strokeWidth);
                    if (drawActiveSegmentOutline) {
                        setVerticalRangeOutlinePath(path, boundingBox, radius, activeSegmentTop, activeSegmentBottom);
                        canvas.drawPath(path, paint);
                    }
                    else {
                        canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                    }

                    if (drawActiveSegmentOutline) {
                        setVerticalRangeSegmentPath(path, boundingBox, activeSegmentTop, activeSegmentBottom, activeRadius);
                        paint.setStyle(Paint.Style.STROKE);
                        paint.setColor(activeColor);
                        paint.setStrokeWidth(activeStrokeWidth);
                        canvas.drawPath(path, paint);
                        paint.setStrokeWidth(strokeWidth);
                    }
                }

                if (editSelected) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setColor(activeColor);
                    paint.setStrokeWidth(activeStrokeWidth);
                    canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, activeRadius, activeRadius, paint);
                    paint.setStrokeWidth(strokeWidth);
                }
                break;
            }
            case STICK: {
                int cx = boundingBox.centerX();
                int cy = boundingBox.centerY();
                int oldColor = paint.getColor();
                canvas.drawCircle(cx, cy, boundingBox.height() * 0.5f, paint);

                float thumbstickX = currentPosition != null ? currentPosition.x : cx;
                float thumbstickY = currentPosition != null ? currentPosition.y : cy;

                short thumbRadius = (short) (snappingSize * 3.5f * scale);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(ColorUtils.setAlphaComponent(contentColor, Math.min(50, contentColor >>> 24)));
                canvas.drawCircle(thumbstickX, thumbstickY, thumbRadius, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(oldColor);
                canvas.drawCircle(thumbstickX, thumbstickY, thumbRadius + strokeWidth * 0.5f, paint);
                break;
            }
            case MOUSE_WHEEL:
            case NOTEBOOK_TOUCHPAD:
                notebook().draw(canvas, boundingBox, paint);
                break;
            case TRACKPAD: {
                float radius = boundingBox.height() * 0.15f;
                canvas.drawRoundRect(boundingBox.left, boundingBox.top, boundingBox.right, boundingBox.bottom, radius, radius, paint);
                float offset = strokeWidth * 2.5f;
                float innerStrokeWidth = strokeWidth * 2;
                float innerHeight = boundingBox.height() - offset * 2;
                radius = (innerHeight / boundingBox.height()) * radius - (innerStrokeWidth * 0.5f + strokeWidth * 0.5f);
                paint.setStrokeWidth(innerStrokeWidth);
                canvas.drawRoundRect(boundingBox.left + offset, boundingBox.top + offset, boundingBox.right - offset, boundingBox.bottom - offset, radius, radius, paint);
                break;
            }
            case SHOOTER_MODE: {
                float cx = boundingBox.centerX();
                float cy = boundingBox.centerY();
                float halfW = boundingBox.width() * 0.5f;

                if (selected || pressedFace) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(ColorUtils.setAlphaComponent(primaryColor, pressedFace ? primaryColor >>> 24 : Math.min(80, primaryColor >>> 24)));
                    canvas.drawCircle(cx, cy, halfW, paint);
                }

                // Draw outline
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(primaryColor);
                paint.setStrokeWidth(strokeWidth);
                canvas.drawCircle(cx, cy, halfW, paint);

                // Draw icon or fallback text
                if (iconId > 0) {
                    drawIcon(canvas, cx, cy, boundingBox.width(), boundingBox.height(), iconId, contentColor);
                } else {
                    String displayText = (text != null && !text.isEmpty()) ? text : "DJ";
                    paint.setTextSize(Math.min(getTextSizeForWidth(paint, displayText, boundingBox.width() - strokeWidth * 2), snappingSize * 2 * scale));
                    paint.setTextAlign(Paint.Align.CENTER);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(contentColor);
                    canvas.drawText(displayText, cx, (cy - ((paint.descent() + paint.ascent()) * 0.5f)), paint);
                }
                break;
            }
            case PARTY_MONITOR: {
                app.gamenative.actionbar.PartyMonitorFace.draw(
                        inputControlsView,
                        canvas,
                        boundingBox,
                        partyMonitorLayout,
                        partyMonitorShowSelf,
                        pressedPartyMemberIndex,
                        normalColor >>> 24,
                        inputControlsView.isEditMode(),
                        editSelected
                );
                break;
            }
            case ENEMY_MONITOR: {
                app.gamenative.actionbar.EnemyMonitorFace.draw(
                        inputControlsView,
                        canvas,
                        boundingBox,
                        enemyMonitorLayout,
                        enemyMonitorMaxCount,
                        pressedEnemyMonitorIndex,
                        normalColor >>> 24,
                        inputControlsView.isEditMode(),
                        editSelected
                );
                break;
            }
        }
    }

    private void drawIcon(Canvas canvas, float cx, float cy, float width, float height, int iconId, int tintColor) {
        Paint paint = inputControlsView.getPaint();
        Bitmap icon = inputControlsView.getIcon((byte)iconId);
        paint.setColorFilter(new PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN));
        int margin = (int)(inputControlsView.getSnappingSize() * (shape == Shape.CIRCLE || shape == Shape.SQUARE ? 2.0f : 1.0f) * scale);
        int halfSize = (int)((Math.min(width, height) - margin) * 0.5f);

        Rect srcRect = new Rect(0, 0, icon.getWidth(), icon.getHeight());
        Rect dstRect = new Rect((int)(cx - halfSize), (int)(cy - halfSize), (int)(cx + halfSize), (int)(cy + halfSize));
        canvas.drawBitmap(icon, srcRect, dstRect, paint);
        paint.setColorFilter(null);
    }

    public JSONObject toJSONObject() {
        try {
            JSONObject elementJSONObject = new JSONObject();
            elementJSONObject.put("type", type.name());
            elementJSONObject.put("shape", shape.name());
            Set<ControlLayer> layers = getControlLayers();
            if (!layers.contains(ControlLayer.SHARED)) {
                elementJSONObject.put("controlLayer", layers.iterator().next().name());
                if (layers.size() > 1) {
                    JSONArray layersJSONArray = new JSONArray();
                    for (ControlLayer layer : layers) layersJSONArray.put(layer.name());
                    elementJSONObject.put("controlLayers", layersJSONArray);
                }
            }
            if (type == Type.MODE_SHIFT) elementJSONObject.put("modeShiftTarget", modeShiftTarget.name());

            JSONArray bindingsJSONArray = new JSONArray();
            for (BindingCombo binding : bindings) bindingsJSONArray.put(binding.toJsonValue());

            elementJSONObject.put("bindings", bindingsJSONArray);
            elementJSONObject.put("scale", Float.valueOf(scale));
            if (isLayoutMenu()) {
                elementJSONObject.put("layoutMenu", layoutMenuId);
                elementJSONObject.put("menuWidth", menuWidthPercent);
                elementJSONObject.put("menuHeight", menuHeightPercent);
            }
            if (!parentCanvasId.isEmpty()) elementJSONObject.put("parentCanvas", parentCanvasId);
            elementJSONObject.put("x", parentCanvasId.isEmpty() ? (float)x / inputControlsView.getMaxWidth() : canvasX);
            elementJSONObject.put("y", parentCanvasId.isEmpty() ? inputControlsView.toLayoutY(y) : canvasY);
            elementJSONObject.put("toggleSwitch", toggleSwitch);
            elementJSONObject.put("text", text);
            elementJSONObject.put("iconId", iconId);
            if (activateOnRelease) elementJSONObject.put("activateOnRelease", true);
            if (autoRepeatEnabled) elementJSONObject.put("autoRepeat", true);
            if (autoRepeatLockMode == AutoRepeatLockMode.HOLD) elementJSONObject.put("autoRepeatLockMode", autoRepeatLockMode.name());
            if (autoRepeatIntervalMs != DEFAULT_AUTO_REPEAT_INTERVAL_MS) elementJSONObject.put("autoRepeatIntervalMs", autoRepeatIntervalMs);
            if (usesActionBar()) elementJSONObject.put("actionBarSlot", actionBarSlot);
            if (!wowIconKey.isEmpty()) elementJSONObject.put("wowIconKey", wowIconKey);
            if (showIconLabel) elementJSONObject.put("showIconLabel", true);
            if (Math.abs(iconLabelScale - DEFAULT_ICON_LABEL_SCALE) > 0.001f) {
                elementJSONObject.put("iconLabelScale", (double) iconLabelScale);
            }
            if (type == Type.STICK) {
                if (stickDeadzoneX >= 0f) elementJSONObject.put("stickDeadzoneX", (double) stickDeadzoneX);
                if (stickDeadzoneY >= 0f) elementJSONObject.put("stickDeadzoneY", (double) stickDeadzoneY);
                elementJSONObject.put("stickSensitivityX", (double) stickSensitivityX);
                elementJSONObject.put("stickSensitivityY", (double) stickSensitivityY);
            }
            if (usesTouchpadSurface()) elementJSONObject.put("touchpadSensitivity", touchpadSensitivity);
            if (!RadialMenu.DEFAULT_ID.equals(radialMenuId)) elementJSONObject.put("radialMenuId", radialMenuId);

            if (type == Type.RANGE_BUTTON && range != null) {
                elementJSONObject.put("range", range.name());
                if (orientation != 0) elementJSONObject.put("orientation", orientation);
                if (scrollLocked) elementJSONObject.put("scrollLocked", true);
            }

            if (type == Type.SHOOTER_MODE) {
                elementJSONObject.put("shooterMovementType", shooterMovementType);
                elementJSONObject.put("shooterLookType", shooterLookType);
                elementJSONObject.put("shooterLookSensitivity", (double) shooterLookSensitivity);
                elementJSONObject.put("shooterJoystickSize", (double) shooterJoystickSize);
            }
            if (type == Type.PARTY_MONITOR) {
                elementJSONObject.put("partyLayout", partyMonitorLayout);
                elementJSONObject.put("partyShowSelf", partyMonitorShowSelf);
            }
            if (type == Type.ENEMY_MONITOR) {
                elementJSONObject.put("enemyLayout", enemyMonitorLayout);
                elementJSONObject.put("enemyMaxCount", enemyMonitorMaxCount);
            }

            if (buttonColor != DEFAULT_BUTTON_COLOR) elementJSONObject.put("buttonColor", formatRgbColor(buttonColor));
            if (buttonFillColor != DEFAULT_BUTTON_FILL_COLOR) elementJSONObject.put("buttonFillColor", formatRgbColor(buttonFillColor));
            if (buttonActiveColorCustom || buttonActiveColor != DEFAULT_BUTTON_ACTIVE_COLOR) elementJSONObject.put("buttonActiveColor", formatRgbColor(buttonActiveColor));
            if (buttonOpacity >= 0) elementJSONObject.put("buttonOpacity", (double)buttonOpacity);
            if (buttonStrokeScale != DEFAULT_BUTTON_STROKE_SCALE) elementJSONObject.put("buttonStrokeScale", (double)buttonStrokeScale);
            if (type == Type.BUTTON && lookThrough != null) elementJSONObject.put("lookThrough", lookThrough);
            if (type == Type.BUTTON && !shooterLookThrough) elementJSONObject.put("shooterLookThrough", false);

            return elementJSONObject;
        }
        catch (JSONException e) {
            return null;
        }
    }

    public boolean containsPoint(float x, float y) {
        return getBoundingBox().contains((int)(x + 0.5f), (int)(y + 0.5f));
    }

    private boolean isKeepButtonPressedAfterMinTime() {
        BindingCombo bindingCombo = getBindingComboAt(0);
        return !usesActionBar() && !usesToggleSwitch() &&
                (bindingCombo.contains(Binding.GAMEPAD_BUTTON_L3) || bindingCombo.contains(Binding.GAMEPAD_BUTTON_R3));
    }

    private boolean isGyroModifierControl() {
        int dispatchableBindingCount;
        switch (type) {
            case BUTTON:
                dispatchableBindingCount = Math.min(2, bindings.length);
                break;
            case D_PAD:
            case STICK:
            case TRACKPAD:
                dispatchableBindingCount = bindings.length;
                break;
            default:
                dispatchableBindingCount = 0;
                break;
        }
        for (int i = 0; i < dispatchableBindingCount; i++) {
            if (bindings[i].contains(Binding.GYRO_MODIFIER)) return true;
        }
        return false;
    }

    private boolean isAppActionControl() {
        for (int i = 0; i < 2; i++) {
            BindingCombo combo = getBindingComboAt(i);
            if (combo.contains(Binding.NAVIGATION_AUTO_RUN)
                    || combo.contains(Binding.COMBAT_ASSIST_TAP)
                    || combo.contains(Binding.COMBAT_ASSIST_TOGGLE)
                    || combo.contains(Binding.COMBAT_AUTO_ENGAGE_TOGGLE)
                    || combo.contains(Binding.CLICK_TARGET_NAMEPLATE_LEFT)
                    || combo.contains(Binding.CLICK_TARGET_NAMEPLATE_RIGHT)) {
                return true;
            }
        }
        return false;
    }

    private boolean usesToggleSwitch() {
        return !usesActionBar() && toggleSwitch && !isGyroModifierControl() && !isAppActionControl();
    }

    public String getRadialMenuId() {
        return radialMenuId;
    }

    public void setRadialMenuId(String menuId) {
        radialMenuId = menuId == null || menuId.isEmpty() ? RadialMenu.DEFAULT_ID : menuId;
    }

    public boolean isRadialMenuButton() {
        return type == Type.BUTTON && !usesActionBar() &&
                (getBindingComboAt(0).contains(Binding.OPEN_RADIAL_MENU) ||
                        getBindingComboAt(1).contains(Binding.OPEN_RADIAL_MENU));
    }

    private boolean handleRadialMenuDirectionalMove(int pointerId, boolean[] directionalStates, float x, float y) {
        if (radialMenuTouchActive) {
            inputControlsView.handleRadialMenuTouchMove(pointerId, x, y);
            inputControlsView.invalidate();
            return true;
        }

        for (byte i = 0; i < directionalStates.length && i < bindings.length; i++) {
            if (getBindingComboAt(i).contains(Binding.OPEN_RADIAL_MENU) && directionalStates[i]) {
                releaseActiveDirectionalStates();
                radialMenuTouchActive = true;
                inputControlsView.handleRadialMenuTouchDown(pointerId, x, y, radialMenuId, getBoundingBox().top);
                inputControlsView.invalidate();
                return true;
            }
        }

        return false;
    }

    private void releaseActiveDirectionalStates() {
        for (byte i = 0; i < states.length && i < bindings.length; i++) {
            if (states[i]) handleBindingInputEvent(i, false);
            else if (gamepadAxisActive[i]) {
                Binding gamepadAxisBinding = findGamepadAxisBinding(getBindingComboAt(i));
                if (gamepadAxisBinding != Binding.NONE) {
                    inputControlsView.handleInputEvent(gamepadAxisBinding, false, 0);
                }
            }
            states[i] = false;
            gamepadAxisActive[i] = false;
        }
    }

    /** True while the initial touch is being applied, so the D-pad's first direction doesn't tick twice. */
    private boolean touchDownInProgress;

    public boolean handleTouchDown(int pointerId, float x, float y) {
        if (usesTouchpadSurface()) return notebook().down(getBoundingBox(), pointerId, x, y);
        if (currentPointerId == -1 && containsPoint(x, y)) {
            currentPointerId = pointerId;
            currentPointerActivatedButtonBindings = false;
            inputControlsView.invalidate();
            if (type == Type.BUTTON) {
                if (isRadialMenuButton()) {
                    inputControlsView.handleRadialMenuTouchDown(pointerId, x, y, radialMenuId, getBoundingBox().top);
                    inputControlsView.invalidate();
                    return true;
                }
                if (autoRepeatLocked) {
                    // Tapping a locked button only unlocks it; it never sends an extra press.
                    stopAutoRepeat();
                    autoRepeatSwallowTouch = true;
                    return true;
                }
                if (autoRepeatGestureAvailable()) beginLockGesture(x, y);
                if (activateOnRelease) {
                    finishGamepadPulse();
                    releaseArmed = true;
                    inputControlsView.postDelayed(previewAfterHold, android.view.ViewConfiguration.getLongPressTimeout());
                    return true;
                }
                if (isKeepButtonPressedAfterMinTime()) touchTime = System.currentTimeMillis();
                if (!usesToggleSwitch() || !selected) {
                    currentPointerActivatedButtonBindings = true;
                    handleBindingInputEvent(0, true);
                    handleBindingInputEvent(1, true);
                }
                inputControlsView.invalidate();
                return true;
            }
            else if (type == Type.SHOOTER_MODE) {
                // Toggle handled on touch up
                return true;
            }
            else if (type == Type.RANGE_BUTTON) {
                scroller.handleTouchDown(x, y);
                return true;
            }
            else if (type == Type.PARTY_MONITOR) {
                int member = app.gamenative.actionbar.PartyMonitorFace.hitMemberIndex(
                        getBoundingBox(), x, y, partyMonitorLayout, partyMonitorShowSelf);
                if (member <= 0) {
                    currentPointerId = -1;
                    return false;
                }
                pressedPartyMemberIndex = member;
                pressedPartyBinding = app.gamenative.actionbar.PartyMonitorFace.bindingForMember(member);
                if (!pressedPartyBinding.isEmpty()) {
                    inputControlsView.handleInputEvent(pressedPartyBinding, true, 0f, bindingSources[0]);
                }
                inputControlsView.invalidate();
                return true;
            }
            else if (type == Type.ENEMY_MONITOR) {
                int enemy = app.gamenative.actionbar.EnemyMonitorFace.hitEnemyIndex(
                        getBoundingBox(), x, y, enemyMonitorLayout, enemyMonitorMaxCount);
                if (enemy <= 0) {
                    currentPointerId = -1;
                    return false;
                }
                pressedEnemyMonitorIndex = enemy;
                inputControlsView.invalidate();
                return true;
            }
            else {
                if (type == Type.TRACKPAD) {
                    if (currentPosition == null) currentPosition = new PointF();
                    currentPosition.set(x, y);
                }
                touchDownInProgress = true;
                try {
                    return handleTouchMove(pointerId, x, y);
                } finally {
                    touchDownInProgress = false;
                }
            }
        }
        else return false;
    }

    public boolean handleTouchMove(int pointerId, float x, float y) {
        if (usesTouchpadSurface()) return notebook != null && notebook.move(pointerId, x, y, touchpadSensitivity);
        if (pointerId == currentPointerId && isRadialMenuButton()) {
            inputControlsView.handleRadialMenuTouchMove(pointerId, x, y);
            return true;
        }

        if (pointerId == currentPointerId && (type == Type.BUTTON || type == Type.SHOOTER_MODE)) {
            trackAutoRepeatPointer(pointerId, x, y);
            cancelReleaseOutside(pointerId, x, y);
            return true;
        }

        if (pointerId == currentPointerId && (type == Type.D_PAD || type == Type.STICK || type == Type.TRACKPAD)) {
            float deltaX, deltaY;
            Rect boundingBox = getBoundingBox();
            float radius = boundingBox.width() * 0.5f;
            TouchpadView touchpadView =  inputControlsView.getTouchpadView();

            if (type == Type.TRACKPAD) {
                if (currentPosition == null) currentPosition = new PointF();
                float[] deltaPoint = touchpadView.computeDeltaPoint(currentPosition.x, currentPosition.y, x, y);
                deltaX = deltaPoint[0];
                deltaY = deltaPoint[1];
                currentPosition.set(x, y);
            }
            else {
                float localX = x - boundingBox.left;
                float localY = y - boundingBox.top;
                float offsetX = localX - radius;
                float offsetY = localY - radius;

                float distance = Mathf.lengthSq(radius - localX, radius - localY);
                if (distance > radius * radius) {
                    float angle = (float)Math.atan2(offsetY, offsetX);
                    offsetX = (float)(Math.cos(angle) * radius);
                    offsetY = (float)(Math.sin(angle) * radius);
                }

                deltaX = Mathf.clamp(offsetX / radius, -1, 1);
                deltaY = Mathf.clamp(offsetY / radius, -1, 1);
            }

            if (type == Type.STICK) {
                if (currentPosition == null) currentPosition = new PointF();
                currentPosition.x = boundingBox.left + deltaX * radius + radius;
                currentPosition.y = boundingBox.top + deltaY * radius + radius;
                float thresholdX = stickDeadzoneX < 0f ? STICK_DEAD_ZONE : Math.max(Float.MIN_VALUE, stickDeadzoneX);
                float thresholdY = stickDeadzoneY < 0f ? STICK_DEAD_ZONE : Math.max(Float.MIN_VALUE, stickDeadzoneY);
                final boolean[] states = {deltaY <= -thresholdY, deltaX >= thresholdX, deltaY >= thresholdY, deltaX <= -thresholdX};
                if (handleRadialMenuDirectionalMove(pointerId, states, x, y)) return true;
                BindingCombo forward = getBindingComboAt(0);
                if (forward.contains(Binding.GAMEPAD_LEFT_THUMB_UP) || forward.contains(Binding.KEY_W) || forward.contains(Binding.KEY_UP)) {
                    inputControlsView.movementStickMoved(pointerId, deltaX, deltaY);
                }

                for (byte i = 0; i < 4; i++) {
                    boolean horizontal = i == 1 || i == 3;
                    float value = horizontal ? deltaX : deltaY;
                    float sensitivity = horizontal ? stickSensitivityX : stickSensitivityY;
                    BindingCombo bindingCombo = getBindingComboAt(i);
                    Binding binding = bindingCombo.getPrimaryBinding();
                    Binding gamepadAxisBinding = findGamepadAxisBinding(bindingCombo);
                    if (gamepadAxisBinding != Binding.NONE && !bindingCombo.isSequence()) {
                        float deadzone = horizontal ? stickDeadzoneX : stickDeadzoneY;
                        if (deadzone < 0f) deadzone = .01f;
                        float outside = Math.max(0f, Math.abs(value) - deadzone);
                        // Keep the existing 1% response curve and full travel even with a large deadzone.
                        value = Mathf.clamp(outside * (.99f / (1f - deadzone)) * Mathf.sign(value) * STICK_SENSITIVITY, -1, 1);
                        value = Mathf.clamp(value * sensitivity, -1, 1);
                        inputControlsView.handleInputEvent(gamepadAxisBinding, true, value);
                        gamepadAxisActive[i] = value != 0;
                        boolean nextState = states[i];
                        if (!bindingCombo.isSingleBinding() && this.states[i] != nextState) {
                            handleSimultaneousBindingMembers(
                                    i,
                                    gamepadAxisBinding,
                                    nextState,
                                    value);
                        }
                        this.states[i] = bindingCombo.isSingleBinding() || nextState;
                    }
                    else {
                        if (binding.isMouseMove()) value *= sensitivity;
                        boolean state = binding.isMouseMove() ? (states[i] || states[(i+2)%4]) : states[i];
                        if (binding.isMouseMove() || this.states[i] != state) {
                            handleBindingInputEvent(i, state, value);
                        }
                        this.states[i] = state;
                    }
                }

                inputControlsView.invalidate();
            }
            else if (type == Type.TRACKPAD) {
                final boolean[] states = {deltaY <= -TRACKPAD_MIN_SPEED, deltaX >= TRACKPAD_MIN_SPEED, deltaY >= TRACKPAD_MIN_SPEED, deltaX <= -TRACKPAD_MIN_SPEED};
                if (handleRadialMenuDirectionalMove(pointerId, states, x, y)) return true;
                int cursorDx = 0;
                int cursorDy = 0;

                for (byte i = 0; i < 4; i++) {
                    float value = (i == 1 || i == 3 ? deltaX : deltaY);
                    BindingCombo bindingCombo = getBindingComboAt(i);
                    Binding binding = bindingCombo.getPrimaryBinding();
                    Binding mouseMoveBinding = findMouseMoveBinding(bindingCombo);
                    if (mouseMoveBinding != Binding.NONE && !bindingCombo.isSequence()) {
                        if (Math.abs(value) > TouchpadView.CURSOR_ACCELERATION_THRESHOLD) {
                            value *= TouchpadView.CURSOR_ACCELERATION;
                        }
                        if (mouseMoveBinding == Binding.MOUSE_MOVE_LEFT || mouseMoveBinding == Binding.MOUSE_MOVE_RIGHT) {
                            cursorDx = Mathf.roundPoint(value);
                        }
                        else {
                            cursorDy = Mathf.roundPoint(value);
                        }
                        boolean nextState = states[i];
                        if (!bindingCombo.isSingleBinding() && this.states[i] != nextState) {
                            handleSimultaneousBindingMembers(
                                    i,
                                    mouseMoveBinding,
                                    nextState,
                                    Mathf.clamp(value, -1, 1));
                        }
                        this.states[i] = nextState;
                    }
                    else {
                        Binding gamepadAxisBinding = findGamepadAxisBinding(bindingCombo);
                        if (gamepadAxisBinding != Binding.NONE && !bindingCombo.isSequence()) {
                            if (interpolator == null) interpolator = new CubicBezierInterpolator();
                            if (Math.abs(value) > TRACKPAD_ACCELERATION_THRESHOLD) value *= STICK_SENSITIVITY;
                            interpolator.set(0.075f, 0.95f, 0.45f, 0.95f);
                            float interpolatedValue = interpolator.getInterpolation(Math.min(1.0f, Math.abs(value / TRACKPAD_MAX_SPEED)));
                            float gamepadOffset = Mathf.clamp(interpolatedValue * Mathf.sign(value), -1, 1);
                            inputControlsView.handleInputEvent(gamepadAxisBinding, true, gamepadOffset);
                            gamepadAxisActive[i] = gamepadOffset != 0;
                            boolean nextState = states[i];
                            if (!bindingCombo.isSingleBinding() && this.states[i] != nextState) {
                                handleSimultaneousBindingMembers(
                                        i,
                                        gamepadAxisBinding,
                                        nextState,
                                        gamepadOffset);
                            }
                            this.states[i] = bindingCombo.isSingleBinding() || nextState;
                        }
                        else if (bindingCombo.isSingleBinding() &&
                                (binding == Binding.MOUSE_SCROLL_UP || binding == Binding.MOUSE_SCROLL_DOWN)) {
                            // Wheel ticks are pulses, not held buttons. Repeat for each active movement sample.
                            if (states[i]) {
                                handleBindingInputEvent(i, true, value);
                                handleBindingInputEvent(i, false, value);
                            }
                            this.states[i] = false;
                        }
                        else if (this.states[i] != states[i]) {
                            handleBindingInputEvent(i, states[i], value);
                            this.states[i] = states[i];
                        }
                    }
                }

                if (cursorDx != 0 || cursorDy != 0) inputControlsView.getXServer().injectPointerMoveDelta(cursorDx, cursorDy);
            }
            else {
                final boolean[] states = {deltaY <= -DPAD_DEAD_ZONE, deltaX >= DPAD_DEAD_ZONE, deltaY >= DPAD_DEAD_ZONE, deltaX <= -DPAD_DEAD_ZONE};
                if (handleRadialMenuDirectionalMove(pointerId, states, x, y)) return true;

                // Release transitions first because opposing stick and mouse-move
                // bindings share an axis. An inactive direction must not clear an
                // active direction later in the same update.
                for (byte i = 0; i < 4; i++) {
                    float value = i == 1 || i == 3 ? deltaX : deltaY;
                    if (this.states[i] && !states[i]) {
                        handleBindingInputEvent(i, false, value);
                    }
                }

                boolean newDirection = false;
                for (byte i = 0; i < 4; i++) {
                    float value = i == 1 || i == 3 ? deltaX : deltaY;
                    if (states[i]) handleBindingInputEvent(i, true, value);
                    newDirection |= states[i] && !this.states[i];
                    this.states[i] = states[i];
                }
                // Sliding onto a new direction ticks lightly; the first touch is covered by the press haptic.
                if (newDirection && !touchDownInProgress) inputControlsView.performSelectionHaptic();

                inputControlsView.invalidate();
            }

            return true;
        }
        else if (pointerId == currentPointerId && type == Type.RANGE_BUTTON) {
            scroller.handleTouchMove(x, y);
            return true;
        }
        else if (pointerId == currentPointerId && type == Type.PARTY_MONITOR) {
            return true;
        }
        else if (pointerId == currentPointerId && type == Type.ENEMY_MONITOR) {
            int next = app.gamenative.actionbar.EnemyMonitorFace.hitEnemyIndex(
                    getBoundingBox(), x, y, enemyMonitorLayout, enemyMonitorMaxCount);
            if (next != pressedEnemyMonitorIndex) {
                pressedEnemyMonitorIndex = next;
                inputControlsView.invalidate();
            }
            return true;
        }
        else return false;
    }

    public boolean finishNotebookTouch(int id, float x, float y, boolean canceled) {
        if (notebook == null) return false;
        if (canceled) return notebook.cancelPointer(id);
        notebook.move(id, x, y, touchpadSensitivity);
        return notebook.up(id);
    }

    public boolean handleTouchUp(int pointerId) {
        if (type == Type.STICK && pointerId == currentPointerId) inputControlsView.movementStickReleased(pointerId);
        if (usesTouchpadSurface()) return notebook != null && notebook.up(pointerId);
        if (pointerId == currentPointerId) {
            if (radialMenuTouchActive) {
                radialMenuTouchActive = false;
                releaseActiveDirectionalStates();
                inputControlsView.handleRadialMenuTouchUp(pointerId, true);
                if (currentPosition != null) currentPosition = null;
                currentPointerId = -1;
                inputControlsView.invalidate();
                return true;
            }

            if (type == Type.BUTTON) {
                if (isRadialMenuButton()) {
                    inputControlsView.handleRadialMenuTouchUp(pointerId, true);
                    currentPointerId = -1;
                    inputControlsView.invalidate();
                    return true;
                }
                if (autoRepeatSwallowTouch) {
                    autoRepeatSwallowTouch = false;
                    currentPointerId = -1;
                    inputControlsView.invalidate();
                    return true;
                }
                boolean lockNow = lockBadgeShown && lockBadgeHot && autoRepeatGestureAvailable();
                boolean releasedOutside = releaseArmed && lockBadgeShown && !lockNow && !containsPoint(lockLastX, lockLastY);
                endLockGesture();
                if (lockNow) {
                    boolean neverFired = releaseArmed;
                    clearReleasePreview();
                    boolean keepHeld = !neverFired && currentPointerActivatedButtonBindings
                            && autoRepeatLockMode == AutoRepeatLockMode.HOLD;
                    if (currentPointerActivatedButtonBindings && !keepHeld) {
                        handleBindingInputEvent(0, false);
                        handleBindingInputEvent(1, false);
                        inputControlsView.flushPendingGamepad();
                    }
                    if (keepHeld) autoRepeatTapDown = true;
                    currentPointerActivatedButtonBindings = false;
                    touchTime = null;
                    currentPointerId = -1;
                    startAutoRepeat(neverFired);
                    return true;
                }
                if (releasedOutside) {
                    cancelTouch();
                    return true;
                }
                if (releaseArmed) {
                    clearReleasePreview();
                    if (!usesToggleSwitch() || !selected) {
                        handleBindingInputEvent(0, true);
                        handleBindingInputEvent(1, true);
                    }
                    if (needsGamepadPulse()) {
                        gamepadPulse = true;
                        inputControlsView.flushPendingGamepad();
                        inputControlsView.postDelayed(endGamepadPulse, 80);
                    }
                }
                if (isKeepButtonPressedAfterMinTime() && touchTime != null) {
                    selected = (System.currentTimeMillis() - (long)touchTime) > BUTTON_MIN_TIME_TO_KEEP_PRESSED;
                    if (!selected) {
                        handleBindingInputEvent(0, false);
                        handleBindingInputEvent(1, false);
                    }
                    touchTime = null;
                    inputControlsView.invalidate();
                }
                else if (!gamepadPulse && (!usesToggleSwitch() || selected)) {
                    handleBindingInputEvent(0, false);
                    handleBindingInputEvent(1, false);
                }

                if (usesToggleSwitch()) {
                    selected = !selected;
                    inputControlsView.invalidate();
                }
                else {
                    inputControlsView.invalidate();
                }
                currentPointerActivatedButtonBindings = false;
            }
            else if (type == Type.RANGE_BUTTON || type == Type.D_PAD || type == Type.STICK || type == Type.TRACKPAD) {
                releaseActiveDirectionalStates();

                if (type == Type.RANGE_BUTTON) {
                    scroller.handleTouchUp();
                }
                else if (type == Type.STICK) {
                    inputControlsView.invalidate();
                }

                if (currentPosition != null) currentPosition = null;
            }
            else if (type == Type.SHOOTER_MODE) {
                selected = !selected;
                inputControlsView.setShooterModeFromControl(this, selected);
                inputControlsView.invalidate();
            }
            else if (type == Type.PARTY_MONITOR) {
                if (!pressedPartyBinding.isEmpty()) {
                    inputControlsView.handleInputEvent(pressedPartyBinding, false, 0f, bindingSources[0]);
                }
                pressedPartyBinding = BindingCombo.none();
                pressedPartyMemberIndex = 0;
            }
            else if (type == Type.ENEMY_MONITOR) {
                if (pressedEnemyMonitorIndex > 0) {
                    app.gamenative.actionbar.EnemyMonitorFace.selectEnemy(pressedEnemyMonitorIndex);
                }
                pressedEnemyMonitorIndex = 0;
            }
            currentPointerId = -1;
            inputControlsView.invalidate();
            return true;
        }
        return false;
    }

    /** Layer changes also release actions that remain latched after the finger was lifted. */
    public void cancelForLayerChange() {
        boolean latched = type == Type.BUTTON && selected && (usesToggleSwitch() || isKeepButtonPressedAfterMinTime());
        boolean willReleaseOnCancel = currentPointerActivatedButtonBindings;
        stopAutoRepeat();
        cancelTouch();
        if (latched) {
            selected = false;
            if (!willReleaseOnCancel) {
                handleBindingInputEvent(0, false);
                handleBindingInputEvent(1, false);
            }
        }
        for (int i = 0; i < bindings.length; i++) {
            if (bindings[i].isSequence()) inputControlsView.cancelBindingSequenceForSource(bindingSources[i]);
        }
    }

    public boolean cancelTouch() {
        finishGamepadPulse();
        clearReleasePreview();
        endLockGesture();
        autoRepeatSwallowTouch = false;
        if (type == Type.STICK) inputControlsView.movementStickReleased(currentPointerId);
        if (usesTouchpadSurface()) return notebook != null && notebook.cancel();
        if (currentPointerId == -1) return false;

        if (radialMenuTouchActive || isRadialMenuButton()) {
            if (radialMenuTouchActive) releaseActiveDirectionalStates();
            radialMenuTouchActive = false;
            inputControlsView.handleRadialMenuTouchUp(currentPointerId, false);
            if (currentPosition != null) currentPosition = null;
        }
        else if (type == Type.BUTTON) {
            if (currentPointerActivatedButtonBindings) {
                handleBindingInputEvent(0, false);
                handleBindingInputEvent(1, false);
            }
            currentPointerActivatedButtonBindings = false;
            touchTime = null;
        }
        else if (type == Type.RANGE_BUTTON || type == Type.D_PAD || type == Type.STICK || type == Type.TRACKPAD) {
            releaseActiveDirectionalStates();
            if (type == Type.RANGE_BUTTON) scroller.cancelTouch();
            currentPosition = null;
        }
        else if (type == Type.PARTY_MONITOR) {
            if (!pressedPartyBinding.isEmpty()) {
                inputControlsView.handleInputEvent(pressedPartyBinding, false, 0f, bindingSources[0]);
            }
            pressedPartyBinding = BindingCombo.none();
            pressedPartyMemberIndex = 0;
        }
        else if (type == Type.ENEMY_MONITOR) {
            pressedEnemyMonitorIndex = 0;
        }

        currentPointerId = -1;
        inputControlsView.invalidate();
        return true;
    }
}
