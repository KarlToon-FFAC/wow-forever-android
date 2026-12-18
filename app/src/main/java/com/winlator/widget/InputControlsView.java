package com.winlator.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.util.SparseArray;

import androidx.compose.ui.input.pointer.PointerIcon;
import androidx.core.graphics.ColorUtils;

import app.gamenative.R;
import app.gamenative.data.GyroSettings;
import app.gamenative.data.LandscapeJoystickRect;
import app.gamenative.data.ShooterModeConfig;
import com.winlator.inputcontrols.Binding;
import com.winlator.inputcontrols.BindingCombo;
import com.winlator.inputcontrols.ControlElement;
import com.winlator.inputcontrols.ControlLayer;
import com.winlator.inputcontrols.ControlsProfile;
import com.winlator.inputcontrols.ExternalController;
import com.winlator.inputcontrols.ExternalControllerBinding;
import com.winlator.inputcontrols.GamepadState;
import com.winlator.math.Mathf;
import com.winlator.winhandler.MouseEventFlags;
import com.winlator.winhandler.WinHandler;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.XServer;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.Timer;
import java.util.TimerTask;

public class InputControlsView extends View {
    private static final long SHOOTER_SPRINT_TAP_DURATION_MS = 120;
    public static final float DEFAULT_OVERLAY_OPACITY = 0.4f;
    private static final int SEQUENCE_PRESS_MS = 80;
    private boolean editMode = false;
    private final LayoutMenuCanvas layoutMenus = new LayoutMenuCanvas(this);

    public int getLayoutMenuDepth() { return layoutMenus.depth(); }
    public ControlElement getEditingMenu() { return layoutMenus.current(); }
    public boolean enterSelectedMenu() { return editMode && layoutMenus.enter(selectedElement); }
    public void leaveLayoutMenu() { if (layoutMenus.depth() > 0) layoutMenus.popTo(layoutMenus.depth()-1); }
    void menuPageChanged() {
        layoutMenus.invalidateControls();
        if (editMode) {
            clearButtonSelection();
            selectElement(null);
        }
        invalidate();
    }
    void cancelMenuControl(ControlElement child) {
        int pointer = child.getCurrentPointerId();
        if (pointer >= 0) {
            pendingButtonLooks.remove(pointer);
            lookThroughPointerState.release(pointer);
            if (pointer == lookPointerId) releaseShooterLook();
        }
        if (child == activeShooterElement) { child.setSelected(false); setShooterModeActive(false); }
        child.cancelForLayerChange();
        for (int i = modePointers.size()-1; i >= 0; i--) {
            if (modePointers.valueAt(i) != child) continue;
            ControlLayer before = modeLayers.active();
            modeLayers.releaseTouch(modePointers.keyAt(i));
            modePointers.removeAt(i);
            onLayerChanged(before);
        }
        flushPendingGamepad();
    }
    public boolean addLayoutMenu() {
        if (!editMode || profile == null || layoutMenus.depth() >= LayoutMenuCanvas.MAX_DEPTH) return false;
        ControlElement element = new ControlElement(this);
        element.createLayoutMenuId();
        element.setText(getResources().getString(R.string.layout_menu));
        element.setShape(ControlElement.Shape.ROUND_RECT);
        addAtCanvasCenter(element);
        return true;
    }
    private List<ControlElement> editingElements() { return profile.canvasElements(layoutMenus.currentId()); }

    private ControlLayer editorLayer = ControlLayer.BASE;
    private final StickDirectionHaptics stickHaptics = new StickDirectionHaptics(this);
    private final ControlClickHaptics clickHaptics = new ControlClickHaptics(this);
    private final MomentaryControlLayers modeLayers = new MomentaryControlLayers();
    private final SparseArray<ControlElement> modePointers = new SparseArray<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final ColorFilter colorFilter = new PorterDuffColorFilter(0xffffffff, PorterDuff.Mode.SRC_IN);
    private final Point cursor = new Point();
    private boolean readyToDraw = false;
    private boolean moveCursor = false;
    private final Set<Object> activeSequenceOwners = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Binding, Integer> activeSequenceBindings = new EnumMap<>(Binding.class);
    private final Map<Object, Binding> activeSequenceSources = new IdentityHashMap<>();
    private final Map<Object, Object> sequenceStepOwners = new IdentityHashMap<>();
    private int snappingSize = 1;
    private final SnapAxis horizontalSnap = new SnapAxis();
    private final SnapAxis verticalSnap = new SnapAxis();
    private final EqualSpacingSnap horizontalSpacing = new EqualSpacingSnap(true);
    private final EqualSpacingSnap verticalSpacing = new EqualSpacingSnap(false);
    private final ArrayList<Rect> spacingPeers = new ArrayList<>();
    private float offsetX;
    private float offsetY;
    private ControlElement selectedElement;
    private boolean multiSelecting;
    private final Set<ControlElement> selectedButtons = new LinkedHashSet<>();
    private IntConsumer selectionListener;
    private ControlsProfile profile;
    // Retained while the overlay controls are hidden so gyro can keep targeting the active gamepad.
    private ControlsProfile gyroProfile;
    private float overlayOpacity = DEFAULT_OVERLAY_OPACITY;
    private TouchpadView touchpadView;
    private XServer xServer;
    private final Bitmap[] icons = new Bitmap[40];
    private Timer mouseMoveTimer;
    private final PointF mouseMoveOffset = new PointF();
    private boolean showTouchscreenControls = true;
    private boolean separateGameSurface;
    private boolean splitHudMode;
    /** Portrait: fraction of the view height above the traditional control dock (the game pane). */
    private float layoutOriginFraction;
    public void setSplitHudMode(boolean enabled) { splitHudMode = enabled; }

    /** Called with a DOWN that missed every control, so overlays under this view (nameplate numbers) can take it. */
    public interface UnhandledTouchListener { boolean onUnhandledTouch(android.view.MotionEvent event); }
    private UnhandledTouchListener unhandledTouchListener;
    private int unhandledPointerId = -1;
    public void setUnhandledTouchListener(UnhandledTouchListener listener) {
        unhandledTouchListener = listener;
        unhandledPointerId = -1;
    }

    public void setStickHapticsEnabled(boolean value) { stickHaptics.setEnabled(value); }
    public void movementStickMoved(int pointer, float x, float y) { stickHaptics.move(pointer, x, y); }
    public void movementStickReleased(int pointer) { stickHaptics.release(pointer); }

    /**
     * Haptic for a finger landing on a control. With the optional click micro-haptic on, only real click
     * controls tick (never a stick or trackpad drag); with it off the long-standing system virtual-key pulse stays.
     */
    private void controlPressHaptic(ControlElement element) {
        if (clickHaptics.isEnabled()) {
            if (!editMode && ControlClickHaptics.clicks(element.getType())) clickHaptics.press();
        } else {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }

    private void controlPressHaptic() {
        if (clickHaptics.isEnabled()) {
            if (!editMode) clickHaptics.press();
        } else {
            performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }

    /** Light tick for stepping to another item (radial sector or grid cell, D-pad direction change). */
    public void performSelectionHaptic() { if (!editMode) clickHaptics.select(); }

    /** Click for a discrete tap on a touch zone or quadrant. */
    public void performTapHaptic() { if (!editMode) clickHaptics.press(); }

    /** Try-it pulse for the settings menu: always plays (even in edit mode) so the user can verify the setting. */
    public static void previewClickHaptic(android.view.View anyView) { new ControlClickHaptics(anyView).preview(); }

    public void setSeparateGameSurface(boolean separate) {
        separateGameSurface = separate;
    }

    // Shooter mode state
    private boolean shooterModeActive = false;
    /** When true (landscape Forever), stick/zone hits are limited to joystick rectangles. */
    private boolean landscapeShooterCornersEnabled = false;
    private boolean landscapeJoystickZoneEditMode = false;
    private final LandscapeJoystickZoneEditor joystickZoneEditor = new LandscapeJoystickZoneEditor();
    // Dynamic joystick (left side in shooter mode)
    private int joystickPointerId = -1;
    private float joystickCenterX, joystickCenterY;
    private float joystickCurrentX, joystickCurrentY;
    private final boolean[] joystickStates = new boolean[4];
    // Look-around (right side or fire button look-through)
    private int lookPointerId = -1;
    private float lookLastX, lookLastY;
    private float lookAccumX, lookAccumY;
    private float lookDeadzoneAccumX, lookDeadzoneAccumY;
    private float lookSmoothX, lookSmoothY;
    private ControlElement lookFireElement = null;
    // Delays button-originated look/move until the touch becomes an intentional drag.
    private final SparseArray<PendingButtonLook> pendingButtonLooks = new SparseArray<>();
    // General look-through owns one movement-only pointer and quarantines background pointers.
    private final LookThroughPointerState lookThroughPointerState = new LookThroughPointerState();
    private final TouchpadPointerRouter touchpadPointers = new TouchpadPointerRouter();
    private final int lookThroughTouchSlop;
    private final ShooterQuadrantInput quadrantInput;
    private final ShooterZoneTaps zoneTaps;
    private final Map<Binding, Runnable> zoneTapReleases = new EnumMap<>(Binding.class);
    // Right dynamic joystick (for gamepad_right_stick look type)
    private int rightJoystickPointerId = -1;
    private float rightJoystickCenterX, rightJoystickCenterY;
    private float rightJoystickCurrentX, rightJoystickCurrentY;
    private final boolean[] rightJoystickStates = new boolean[4];
    private boolean shooterSprintActive = false;
    private Binding shooterSprintTapBinding = Binding.NONE;
    private final Runnable shooterSprintTapReleaseRunnable = new Runnable() {
        @Override
        public void run() {
            releaseShooterSprintTap();
        }
    };
    private ShooterModeConfig shooterModeConfig = ShooterModeConfig.fromJson("");

    // Container-level shooter mode (auto-replaces STICK elements)
    private boolean containerShooterMode = false;
    private boolean containerShooterModeRuntime = false; // runtime toggle state

    private final GyroController gyroController;
    private volatile boolean gyroEnabled;
    private volatile int gyroMode = GyroSettings.MODE_DISABLED;
    private volatile boolean gyroActive;
    private float baseThumbLX;
    private float baseThumbLY;
    private float baseThumbRX;
    private float baseThumbRY;
    private float gyroThumbLX;
    private float gyroThumbLY;
    private float gyroThumbRX;
    private float gyroThumbRY;

    // Callback invoked when the SHOW_KEYBOARD binding is triggered
    private Runnable showKeyboardCallback;
    // Tracks whether SHOW_KEYBOARD is currently held, so the callback fires once per press (rising edge only)
    private boolean showKeyboardPressed;
    private RadialMenuListener radialMenuListener;
    private boolean radialMenuTouchActive;
    private boolean radialMenuOpen;
    private boolean pendingTouchGamepadUpdate;
    private Object previewOwner;
    private BindingCombo previewDismiss;
    private android.widget.PopupWindow previewPopup;

    public void showButtonPreview(ControlElement button) {
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        if (button.getText() != null && !button.getText().isEmpty()) parts.add(button.getText());
        for (int i = 0; i < 2; i++) {
            BindingCombo combo = button.getBindingComboAt(i);
            if (!combo.isEmpty()) parts.add(combo.toString());
        }
        String detail = parts.isEmpty() ? getResources().getString(R.string.not_set) : android.text.TextUtils.join("\n", parts);
        showPreview(button, button.getActionBarSlot(), detail);
    }

    public void showMenuPreview(com.winlator.inputcontrols.RadialMenu.Slot slot) {
        String detail = slot.getDisplayLabel();
        String keys = slot.getBindingCombo().toString();
        if (slot.getActionBarSlot() == 0 && !slot.getBindingCombo().isEmpty() && !detail.equals(keys)) {
            detail += "\n" + keys;
        }
        showPreview(slot, slot.getActionBarSlot(), detail);
    }

    private void showPreview(Object owner, int slot, String detail) {
        if (previewOwner != null) hideActionPreview(previewOwner);
        previewOwner = owner;
        app.gamenative.actionbar.ActionBarSync.TooltipKeys keys = slot > 0 ? app.gamenative.actionbar.ActionBarSync.tooltipKeys(slot) : null;
        if (keys != null) {
            previewDismiss = keys.getDismiss();
            tapPreviewKey(keys.getShow());
            return;
        }
        if (!isAttachedToWindow()) return;
        if (slot > 0) detail = app.gamenative.actionbar.ActionBarSlot.label(slot) + "\n" + getResources().getString(R.string.button_preview_unavailable);
        android.widget.TextView label = new android.widget.TextView(getContext());
        label.setText(detail);
        label.setTextColor(Color.WHITE);
        label.setBackgroundColor(0xee191622);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        label.setPadding(pad, pad, pad, pad);
        previewPopup = new android.widget.PopupWindow(label, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false);
        previewPopup.setTouchable(false);
        int[] location = new int[2];
        getLocationInWindow(location);
        previewPopup.showAtLocation(this, android.view.Gravity.TOP | android.view.Gravity.CENTER_HORIZONTAL, 0, location[1] + pad);
    }

    private void tapPreviewKey(BindingCombo key) {
        handleInputEvent(key, true);
        handleInputEvent(key, false);
    }

    public void hideActionPreview(Object owner) {
        if (previewOwner != owner) return;
        previewOwner = null;
        if (previewDismiss != null) tapPreviewKey(previewDismiss);
        previewDismiss = null;
        if (previewPopup != null) previewPopup.dismiss();
        previewPopup = null;
    }

    public void flushPendingGamepad() {
        if (pendingTouchGamepadUpdate) commitGamepadState();
    }
    private int radialMenuTouchPointerId = MotionEvent.INVALID_POINTER_ID;

    public interface RadialMenuListener {
        boolean onRadialMenuTouchStart(int pointerId, float x, float y, String menuId, float openerTop);
        void onRadialMenuTouchMove(int pointerId, float x, float y);
        void onRadialMenuTouchEnd(int pointerId, boolean commit);
        void onRadialMenuButtonStateChanged(boolean isDown);
        void onRadialMenuInputCancelled();
    }

    private static class PendingButtonLook {
        private final float startX;
        private final float startY;
        private final ControlElement element;
        private final boolean leftSide;

        private PendingButtonLook(float startX, float startY, ControlElement element, boolean leftSide) {
            this.startX = startX;
            this.startY = startY;
            this.element = element;
            this.leftSide = leftSide;
        }
    }

    @SuppressLint("ResourceType")
    public InputControlsView(Context context) {
        super(context);
        float zoneSlop = getResources().getDisplayMetrics().density * QuadrantDoubleTap.SLOP_DP;
        zoneTaps = new ShooterZoneTaps(zoneSlop);
        quadrantInput = new ShooterQuadrantInput(this);
        gyroController = new GyroController(context, new GyroController.Listener() {
            @Override
            public void onGyroMouseDelta(int x, int y) {
                updateGyroMouse(x, y);
            }

            @Override
            public void onGyroStick(float x, float y, boolean rightStick) {
                updateGyroStick(rightStick, x, y);
            }

            @Override
            public void onGyroActiveChanged(boolean active) {
                gyroActive = active;
                postInvalidateOnAnimation();
            }
        });
        lookThroughTouchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        setBackgroundColor(0x00000000);
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public boolean isEditMode() {
        return editMode;
    }

    public void setEditMode(boolean editMode) {
        if (this.editMode != editMode) {
            stopAllAutoRepeats();
            cancelTouchRouting();
            layoutMenus.popTo(0);
            if (!editMode) setMultiSelecting(false);
        }
        this.editMode = editMode;
        clearEditorSnap();
        gyroController.setEditMode(editMode);
        invalidate(); // Trigger redraw to show/hide grid background immediately
    }

    public ControlLayer getEditorLayer() {
        return editorLayer;
    }

    public void setEditorLayer(ControlLayer layer) {
        if (layer == null || layer == editorLayer) return;
        if (multiSelecting) clearButtonSelection();
        editorLayer = layer;
        if (editMode) layoutMenus.reconcileLayers();
        if (editMode && selectedElement != null && !isInCurrentLayer(selectedElement)) selectElement(null);
        invalidate();
    }

    public synchronized void reconcileLayerSelection() {
        if (!editMode) return;
        layoutMenus.reconcileLayers();
        if (multiSelecting) {
            boolean removed = false;
            java.util.Iterator<ControlElement> it = selectedButtons.iterator();
            while (it.hasNext()) {
                ControlElement button = it.next();
                if (!isInCurrentLayer(button)) {
                    button.setSelected(false);
                    it.remove();
                    removed = true;
                }
            }
            if (removed && selectionListener != null) selectionListener.accept(selectedButtons.size());
        } else if (selectedElement != null && !isInCurrentLayer(selectedElement)) {
            selectElement(null);
        }
        invalidate();
    }

    private boolean isVisibleIn(ControlElement element, ControlLayer layer) {
        return element != null && element.isVisibleOnLayer(layer);
    }

    boolean isInCurrentLayer(ControlElement element) {
        return isVisibleIn(element, editMode ? editorLayer : modeLayers.active());
    }

    public boolean isModeShiftHeld(ControlElement element) {
        return modePointers.indexOfValue(element) >= 0 || modeLayers.isLatched(element.getModeShiftTarget());
    }

    public ControlLayer getActiveControlLayer() {
        return modeLayers.active();
    }

    public void selectControlLayer(ControlLayer layer) {
        ControlLayer previous = modeLayers.active();
        modeLayers.selectLayer(layer);
        onLayerChanged(previous);
        invalidate();
    }

    private void onLayerChanged(ControlLayer previous) {
        if (separateGameSurface && touchpadView != null) {
            touchpadView.setVolumeTouchLayer(modeLayers.volumeTouchLayer());
        }
        ControlLayer current = modeLayers.active();
        if (profile == null || current == previous) return;
        if (!editMode) layoutMenus.reconcileLayers();
        zoneTaps.clear();
        quadrantInput.cancel();
        for (ControlElement element : profile.getElements()) {
            if (!isVisibleIn(element, previous) || isVisibleIn(element, current)) continue;
            int pointer = element.getCurrentPointerId();
            element.cancelForLayerChange();
            if (pointer < 0) continue;
            pendingButtonLooks.remove(pointer);
            lookThroughPointerState.release(pointer);
            if (pointer == lookPointerId) releaseShooterLook();
            if (pointer == joystickPointerId) releaseShooterJoystick();
            if (pointer == rightJoystickPointerId) releaseRightJoystick();
        }
        commitGamepadState();
        invalidate();
    }

    public void setModeShiftToggle(boolean enabled) {
        ControlLayer previous = modeLayers.active();
        modeLayers.setToggle(enabled);
        onLayerChanged(previous);
        invalidate();
    }

    public void onVolumeModeShiftSettingChanged() {
        if (isVolumeModeShiftEnabled()) return;
        ControlLayer previous = modeLayers.active();
        modeLayers.releaseVolumeKeys();
        onLayerChanged(previous);
    }

    public boolean handleVolumeModeShift(KeyEvent event, boolean gameplay) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN) return false;
        long key = ((long)event.getDeviceId() << 32) | code;
        ControlLayer previous = modeLayers.active();
        boolean handled;
        if (event.getAction() == KeyEvent.ACTION_UP) {
            handled = modeLayers.volumeUp(key, event.getDownTime());
        } else if (event.getAction() == KeyEvent.ACTION_DOWN) {
            boolean enabled = gameplay && !editMode && isVolumeModeShiftEnabled() &&
                    ((profile != null && showTouchscreenControls && isShown() && hasWindowFocus()) ||
                     (splitHudMode && touchpadView != null && touchpadView.isShown() && touchpadView.hasWindowFocus()));
            ControlLayer target = code == KeyEvent.KEYCODE_VOLUME_UP ? ControlLayer.A : ControlLayer.B;
            handled = modeLayers.volumeDown(key, event.getDownTime(), event.getRepeatCount() > 0, enabled, target);
        } else {
            return false;
        }
        onLayerChanged(previous);
        return handled;
    }

    private void resetModeHolds() {
        ControlLayer previous = modeLayers.active();
        modeLayers.clear();
        modePointers.clear();
        onLayerChanged(previous);
    }

    private void releaseTransientModeHolds() {
        ControlLayer previous = modeLayers.active();
        modeLayers.releaseTransientHolds();
        modePointers.clear();
        onLayerChanged(previous);
    }

    private boolean captureMenuOrMode(int pointerId, float x, float y, List<ControlElement> elements) {
        ControlElement menu = null;
        for (ControlElement element : elements) {
            if (!isInCurrentLayer(element) || !element.containsPoint(x, y)) continue;
            if (element.getType() == ControlElement.Type.MODE_SHIFT) {
                ControlLayer previous = modeLayers.active();
                modePointers.put(pointerId, element);
                modeLayers.pressTouch(pointerId, element.getModeShiftTarget());
                onLayerChanged(previous);
                controlPressHaptic(element);
                invalidate();
                return true;
            }
            if (menu == null && element.isRadialMenuButton()) menu = element;
        }
        if (menu == null) return false;
        if (!radialMenuTouchActive && menu.handleTouchDown(pointerId, x, y)) {
            controlPressHaptic(menu);
        }
        return true;
    }

    void menuControlDown(int id, float x, float y, List<ControlElement> elements) {
        if (captureMenuOrMode(id, x, y, elements)) return;
        for (ControlElement e : elements) {
            if (e.isLayoutMenu() || !isInCurrentLayer(e)) continue;
            if (e.handleTouchDown(id, x, y)) {
                if (e.getType() == ControlElement.Type.BUTTON && !touchpadView.isTouchscreenMode()) {
                    if ((shooterModeActive || containerShooterModeRuntime) && e.isShooterLookThrough()) startPendingButtonLookPointer(id, x, y, e);
                    else if (e.isLookThrough()) lookThroughPointerState.tryStart(id, x, y, touchpadPointers.hasPointers());
                }
                controlPressHaptic(e);
                break;
            }
        }
    }

    /** Stops every locked auto-repeat button so no timer or held key outlives the session. */
    public void stopAllAutoRepeats() {
        ControlsProfile current = profile;
        if (current == null) return;
        boolean changed = false;
        for (ControlElement element : current.getElements()) changed |= element.stopAutoRepeat();
        if (changed) {
            flushPendingGamepad();
            invalidate();
        }
    }

    public boolean hasLockedAutoRepeat() {
        ControlsProfile current = profile;
        if (current == null) return false;
        for (ControlElement element : current.getElements()) if (element.isAutoRepeatLocked()) return true;
        return false;
    }

    /** Routes motion into button lock gestures; true when a lock badge owns this pointer. */
    private boolean trackAutoRepeatPointers(int pointerId, float x, float y) {
        boolean owned = false;
        for (ControlElement element : layoutMenus.inputTargets()) {
            owned |= element.trackAutoRepeatPointer(pointerId, x, y);
        }
        return owned;
    }

    private void cancelTouchRouting() {
        layoutMenus.cancelTaps();
        releaseTransientModeHolds();
        cancelBindingSequences();
        if (radialMenuTouchActive) handleRadialMenuTouchUp(radialMenuTouchPointerId, false);
        if (radialMenuListener != null) radialMenuListener.onRadialMenuInputCancelled();
        if (profile != null) {
            for (ControlElement element : profile.getElements()) element.cancelTouch();
        }
        releaseAllShooterInputs();
        commitGamepadState();
        if (touchpadView != null) touchpadView.cancelTouchInput();
        touchpadPointers.clear();
        lookThroughPointerState.clear();
    }

    public void setOverlayOpacity(float overlayOpacity) {
        this.overlayOpacity = overlayOpacity;
    }

    public float getOverlayOpacity() {
        return overlayOpacity;
    }

    public int getSnappingSize() {
        return snappingSize;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        snappingSize = Math.max(1, w / 100);
        if (landscapeJoystickZoneEditMode) {
            joystickZoneEditor.ensureLaidOut(w, h);
        }
        if (profile != null && profile.isElementsLoaded() && oldw > 0 && w != oldw) {
            stopAllAutoRepeats();
            cancelTouchRouting();
            if (multiSelecting) clearButtonSelection();
            layoutMenus.popTo(0);
            profile.loadElements(this);
        }
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();

        if (width == 0 || height == 0) {
            readyToDraw = false;
            return;
        }

        readyToDraw = true;

        if (usesQuadrants() && shooterModeConfig.getQuadrantGuides()) {
            quadrantInput.draw(canvas, width, getLayoutOriginY(), height);
        }
        if (editMode) {
            drawGrid(canvas);
            drawCursor(canvas);
        }
        if (landscapeJoystickZoneEditMode) {
            joystickZoneEditor.ensureLaidOut(width, height);
            joystickZoneEditor.draw(
                    canvas,
                    paint,
                    getResources().getString(R.string.landscape_joystick_left),
                    getResources().getString(R.string.landscape_joystick_right)
            );
        }

        if (profile != null) {
            if (!profile.isElementsLoaded()) profile.loadElements(this);
            if (showTouchscreenControls) {
                boolean hasPartyMonitor = false;
                for (ControlElement element : profile.canvasElements("")) {
                    // Hide STICK elements replaced by container shooter mode
                    if (!isInCurrentLayer(element) || isStickHiddenByShooterMode(element)) continue;
                    element.draw(canvas);
                    if (element.getType() == ControlElement.Type.PARTY_MONITOR
                            || element.getType() == ControlElement.Type.ENEMY_MONITOR) {
                        hasPartyMonitor = true;
                    }
                }
                if (!editMode && hasPartyMonitor) {
                    postInvalidateDelayed(120);
                }
            }
        }

        // Draw dynamic joysticks when shooter mode is active
        boolean anyShooterActive = shooterModeActive || containerShooterModeRuntime;
        if (anyShooterActive && joystickPointerId != -1) {
            drawShooterJoystick(canvas);
        }
        if (anyShooterActive && rightJoystickPointerId != -1) {
            float sizeMultiplier = getResolvedLookJoystickSize();
            drawDynamicJoystick(canvas, rightJoystickCenterX, rightJoystickCenterY,
                                rightJoystickCurrentX, rightJoystickCurrentY, sizeMultiplier);
        }

        // Draw container shooter mode toggle button
        if (containerShooterMode && isRuntimeToggleVisible() && !editMode) {
            drawContainerShooterToggle(canvas);
        }

        if (profile != null && showTouchscreenControls) layoutMenus.draw(canvas);
        if (profile != null && showTouchscreenControls && !editMode) {
            for (ControlElement element : layoutMenus.inputTargets()) element.drawAutoRepeatLockBadge(canvas, paint);
        }

        if (editMode && multiSelecting) {
            paint.setColor(0xff50dfdf);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2f * getResources().getDisplayMetrics().density);
            for (ControlElement button : selectedButtons) canvas.drawRect(button.getBoundingBox(), paint);
        }
        if (editMode && selectedElement != null) {
            paint.setColor(0xff50dfdf);
            paint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density));
            if (horizontalSnap.active && !horizontalSpacing.active) canvas.drawLine(horizontalSnap.line, 0, horizontalSnap.line, height, paint);
            if (verticalSnap.active && !verticalSpacing.active) canvas.drawLine(0, verticalSnap.line, width, verticalSnap.line, paint);
            if (horizontalSpacing.active || verticalSpacing.active) {
                int saved = canvas.save();
                canvas.clipRect(layoutMenus.editingBounds());
                paint.setColor(0xffefb45c);
                float tick = 3f * getResources().getDisplayMetrics().density;
                Rect moving = selectedElement.getBoundingBox();
                horizontalSpacing.draw(canvas, paint, moving, tick);
                verticalSpacing.draw(canvas, paint, moving, tick);
                canvas.restoreToCount(saved);
            }
        }

        super.onDraw(canvas);
    }

    private static final class SnapAxis {
        boolean active;
        float raw, distance;
        int half, line, center;
        void clear() { active = false; }
        void begin(float value, int halfSize, float threshold, int grid) {
            clear();
            raw = value;
            half = halfSize;
            distance = threshold;
            center = (int)Mathf.roundTo(value, grid);
        }
        void align(int target, int offset) {
            int candidate = target - offset;
            float delta = Math.abs(raw - candidate);
            if (delta < distance) {
                active = true;
                line = target;
                center = candidate;
                distance = delta;
            }
        }
        void alignBounds(int start, int middle, int end) {
            align(middle, 0);
            align(start, -half);
            align(end, half);
            align(start, half);
            align(end, -half);
        }
    }

    private void clearEditorSnap() {
        horizontalSnap.clear();
        verticalSnap.clear();
        horizontalSpacing.clear();
        verticalSpacing.clear();
        spacingPeers.clear();
    }

    private void moveSelectedElement(float x, float y) {
        Rect bounds = selectedElement.getBoundingBox();
        float threshold = Math.max(2f, snappingSize * .7f);
        horizontalSnap.begin(x, bounds.width() / 2, threshold, snappingSize);
        verticalSnap.begin(y, bounds.height() / 2, threshold, snappingSize);
        Rect content = layoutMenus.editingBounds();
        spacingPeers.clear();
        horizontalSnap.alignBounds(content.left, content.centerX(), content.right);
        verticalSnap.alignBounds(content.top, content.centerY(), content.bottom);
        for (ControlElement other : editingElements()) {
            if (other == selectedElement || !isInCurrentLayer(other) || isStickHiddenByShooterMode(other)) continue;
            Rect r = other.getBoundingBox();
            if (Rect.intersects(content, r)) spacingPeers.add(r);
            horizontalSnap.alignBounds(r.left, r.centerX(), r.right);
            verticalSnap.alignBounds(r.top, r.centerY(), r.bottom);
        }
        float capture = Math.max(threshold, 6f * getResources().getDisplayMetrics().density);
        boolean spacedX = horizontalSpacing.find(x, y, bounds, content, spacingPeers, capture,
                horizontalSnap.active ? horizontalSnap.distance : Float.POSITIVE_INFINITY);
        boolean spacedY = verticalSpacing.find(x, y, bounds, content, spacingPeers, capture,
                verticalSnap.active ? verticalSnap.distance : Float.POSITIVE_INFINITY);
        selectedElement.setX(spacedX ? horizontalSpacing.center : horizontalSnap.center);
        selectedElement.setY(spacedY ? verticalSpacing.center : verticalSnap.center);
        if (layoutMenus.current() != null) selectedElement.saveCanvasPosition(content);
    }

    private void drawGrid(Canvas canvas) {
        canvas.drawColor(0x20000000);
        paint.setStrokeWidth(1f);
        paint.setAntiAlias(false);
        int width = getWidth(), height = getHeight();
        for (int x = 0; x < width; x += snappingSize) {
            paint.setColor(x / snappingSize % 5 == 0 ? 0x30ffffff : 0x12ffffff);
            canvas.drawLine(x, 0, x, height, paint);
        }
        for (int y = 0; y < height; y += snappingSize) {
            paint.setColor(y / snappingSize % 5 == 0 ? 0x30ffffff : 0x12ffffff);
            canvas.drawLine(0, y, width, y, paint);
        }

        paint.setAntiAlias(true);
    }

    private void drawCursor(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(snappingSize * 0.0625f);
        paint.setColor(0xffc62828);

        paint.setAntiAlias(false);
        canvas.drawLine(0, cursor.y, getMaxWidth(), cursor.y, paint);
        canvas.drawLine(cursor.x, 0, cursor.x, getMaxHeight(), paint);

        paint.setAntiAlias(true);
    }

    public synchronized boolean addElement() {
        if (!editMode || profile == null) return false;
        addAtCanvasCenter(new ControlElement(this));
        return true;
    }

    private void addAtCanvasCenter(ControlElement element) {
        element.setControlLayer(editorLayer);
        element.setParentCanvasId(layoutMenus.currentId());
        android.graphics.Rect content = layoutMenus.editingBounds();
        element.setX((int)Mathf.roundTo(content.centerX(), snappingSize));
        int spawnY = layoutMenus.current() == null && getLayoutOriginY() > 0
                ? getLayoutOriginY() + getLayoutHeight() / 2 : content.centerY();
        element.setY((int)Mathf.roundTo(spawnY, snappingSize));
        if (layoutMenus.current() != null) layoutMenus.placeNewControl(element);
        profile.addElement(element);
        profile.save();
        selectElement(element);
    }

    public synchronized boolean duplicateSelectedElement() {
        if (!editMode || multiSelecting || selectedElement == null || profile == null) return false;
        ControlElement copy = selectedElement.copyForView(this);
        android.graphics.Rect bounds = selectedElement.getBoundingBox();
        android.graphics.Rect content = layoutMenus.editingBounds();
        int width = content.width(), height = content.height();
        if (width <= 0 || height <= 0) return false;
        int halfW = Math.min(width / 2, bounds.width() / 2);
        int halfH = Math.min(height / 2, bounds.height() / 2);
        int grid = Math.max(1, snappingSize);
        int srcX = selectedElement.getX(), srcY = selectedElement.getY();
        int step = Math.max(grid, Math.min(halfW, halfH));
        int bestX = Math.max(content.left + halfW, Math.min(content.right - halfW, srcX + grid * 2));
        int bestY = Math.max(content.top + halfH, Math.min(content.bottom - halfH, srcY + grid * 2));
        long bestDistance = Long.MAX_VALUE;
        android.graphics.Rect candidate = new android.graphics.Rect();
        for (int y = content.top + halfH; y <= content.bottom - halfH; y += step) {
            for (int x = content.left + halfW; x <= content.right - halfW; x += step) {
                long dx = x - srcX, dy = y - srcY;
                long distance = dx * dx + dy * dy;
                if (distance >= bestDistance) continue;
                candidate.set(x - halfW, y - halfH, x + halfW, y + halfH);
                boolean free = true;
                for (ControlElement other : editingElements()) {
                    if (isInCurrentLayer(other) && android.graphics.Rect.intersects(candidate, other.getBoundingBox())) {
                        free = false;
                        break;
                    }
                }
                if (free) {
                    bestDistance = distance;
                    bestX = x;
                    bestY = y;
                }
            }
        }
        copy.setX(bestX);
        copy.setY(bestY);
        if (layoutMenus.current() != null) copy.saveCanvasPosition(content);
        profile.copyMenuChildren(selectedElement, copy, this, layoutMenus.depth()+1);
        profile.addElement(copy);
        selectElement(copy);
        profile.save();
        return true;
    }

    public synchronized boolean removeElement() {
        if (editMode && selectedElement != null && profile != null) {
            profile.removeElement(selectedElement);
            selectElement(null);
            profile.save();
            invalidate();
            return true;
        }
        else return false;
    }

    public void setSelectionListener(IntConsumer listener) {
        selectionListener = listener;
        if (listener != null) listener.accept(multiSelecting ? selectedButtons.size() : (selectedElement != null ? 1 : 0));
    }

    public void setMultiSelecting(boolean enable) {
        if (multiSelecting == enable) return;
        ControlElement previous = selectedElement;
        multiSelecting = enable;
        clearButtonSelection();
        selectElement(null);
        if (enable && isBatchButton(previous)) toggleButtonSelection(previous);
    }

    public List<ControlElement> getSelectedButtons() {
        return new ArrayList<>(selectedButtons);
    }

    private boolean isBatchButton(ControlElement button) {
        return button != null && !button.isLayoutMenu() && (button.getType() == ControlElement.Type.BUTTON
                || button.getType() == ControlElement.Type.MODE_SHIFT);
    }

    private void clearButtonSelection() {
        for (ControlElement button : selectedButtons) button.setSelected(false);
        selectedButtons.clear();
        if (selectionListener != null) selectionListener.accept(0);
        invalidate();
    }

    private void toggleButtonSelection(ControlElement button) {
        boolean added = selectedButtons.add(button);
        if (!added) selectedButtons.remove(button);
        button.setSelected(added);
        if (selectionListener != null) selectionListener.accept(selectedButtons.size());
        invalidate();
    }

    public boolean applyButtonAppearance(Float scale, Float opacity, ControlElement.Shape shape) {
        return applyButtonProperties(scale, opacity, shape, null);
    }

    public boolean applyButtonProperties(Float scale, Float opacity, ControlElement.Shape shape, Boolean onRelease) {
        return applyButtonProperties(scale, opacity, shape, onRelease, null, null, null);
    }

    public boolean applyButtonProperties(Float scale, Float opacity, ControlElement.Shape shape, Boolean onRelease,
                                         Boolean autoRepeat, Integer autoRepeatIntervalMs) {
        return applyButtonProperties(scale, opacity, shape, onRelease, autoRepeat, autoRepeatIntervalMs, null);
    }

    public boolean applyButtonProperties(Float scale, Float opacity, ControlElement.Shape shape, Boolean onRelease,
                                         Boolean autoRepeat, Integer autoRepeatIntervalMs,
                                         ControlElement.AutoRepeatLockMode autoRepeatLockMode) {
        return applyButtonProperties(scale, opacity, shape, onRelease, autoRepeat, autoRepeatIntervalMs, autoRepeatLockMode, null);
    }

    public boolean applyButtonProperties(Float scale, Float opacity, ControlElement.Shape shape, Boolean onRelease,
                                         Boolean autoRepeat, Integer autoRepeatIntervalMs,
                                         ControlElement.AutoRepeatLockMode autoRepeatLockMode,
                                         java.util.Set<ControlLayer> controlLayers) {
        if (!editMode || !multiSelecting || profile == null || selectedButtons.isEmpty()) return false;
        if (controlLayers != null && controlLayers.isEmpty()) return false;
        for (ControlElement button : selectedButtons) {
            if (!profile.getElements().contains(button) || !isInCurrentLayer(button)) return false;
        }
        for (ControlElement button : selectedButtons) {
            if (scale != null) button.setScale(scale);
            if (opacity != null) button.setButtonOpacity(opacity);
            if (shape != null) button.setShape(shape);
            if (onRelease != null && button.supportsTriggerTiming()) button.setActivateOnRelease(onRelease);
            if (button.getType() == ControlElement.Type.BUTTON) {
                if (autoRepeat != null) button.setAutoRepeatEnabled(autoRepeat);
                if (autoRepeatLockMode != null) button.setAutoRepeatLockMode(autoRepeatLockMode);
                if (autoRepeatIntervalMs != null) button.setAutoRepeatIntervalMs(autoRepeatIntervalMs);
            }
            if (controlLayers != null && button.getType() != ControlElement.Type.MODE_SHIFT) {
                button.setControlLayers(controlLayers);
            }
        }
        if (controlLayers != null) reconcileLayerSelection();
        profile.save();
        invalidate();
        return true;
    }

    public ControlElement getSelectedElement() {
        return selectedElement;
    }

    private synchronized void deselectAllElements() {
        selectedElement = null;
        if (profile != null) {
            for (ControlElement element : profile.getElements()) element.setSelected(false);
        }
    }

    private void selectElement(ControlElement element) {
        clearEditorSnap();
        deselectAllElements();
        if (element != null) {
            selectedElement = element;
            selectedElement.setSelected(true);
        }
        if (!multiSelecting && selectionListener != null) selectionListener.accept(element != null ? 1 : 0);
        invalidate();
    }

    private boolean volumeModeShiftEnabled;

    public boolean isVolumeModeShiftEnabled() {
        return volumeModeShiftEnabled;
    }

    public void setVolumeModeShiftEnabled(boolean enabled) {
        if (volumeModeShiftEnabled == enabled) return;
        volumeModeShiftEnabled = enabled;
        onVolumeModeShiftSettingChanged();
    }

    public synchronized ControlsProfile getProfile() {
        return profile;
    }

    public void setProfile(ControlsProfile profile) {
        setProfileInternal(profile, false);
    }

    /** Replaces the active profile without making hidden on-screen controls visible again. */
    public void setProfilePreservingOverlayVisibility(ControlsProfile profile) {
        setProfileInternal(profile, true);
    }

    private void setProfileInternal(ControlsProfile profile, boolean preserveOverlayVisibility) {
        stopAllAutoRepeats();
        layoutMenus.popTo(0);
        cancelTouchRouting();

        final boolean profileChanged;
        final boolean overlayProfileVisible;
        synchronized (this) {
            profileChanged = this.gyroProfile != profile;
            overlayProfileVisible = this.profile != null;
        }

        // Gyro callbacks acquire this view's monitor, so stop them before taking it below.
        if (profileChanged) {
            gyroController.setHasProfile(false);
            gyroController.clearModifierSources();
        }

        synchronized (this) {
            if (multiSelecting) clearButtonSelection();
            if (profileChanged) resetThumbContributions();
            if (profile != null) {
                this.profile = preserveOverlayVisibility && !overlayProfileVisible ? null : profile;
                this.gyroProfile = profile;
                GamepadState state = profile.getGamepadState();
                baseThumbLX = Mathf.clamp(state.thumbLX - gyroThumbLX, -1f, 1f);
                baseThumbLY = Mathf.clamp(state.thumbLY - gyroThumbLY, -1f, 1f);
                baseThumbRX = Mathf.clamp(state.thumbRX - gyroThumbRX, -1f, 1f);
                baseThumbRY = Mathf.clamp(state.thumbRY - gyroThumbRY, -1f, 1f);
                deselectAllElements();
            }
            else {
                this.profile = null;
                this.gyroProfile = null;
            }
        }

        onControlsProfileContentChanged(profileChanged);
        gyroController.setHasProfile(profile != null);
    }

    /** Hides the controls profile from drawing without disabling per-game gyro input. */
    public void hideProfileForOverlay() {
        stopAllAutoRepeats();
        cancelTouchRouting();
        synchronized (this) {
            this.profile = null;
        }
    }

    /** Re-evaluates latched gyro activation after the active profile is edited in place. */
    public void onControlsProfileContentChanged(boolean profileContentReplaced) {
        if (profileContentReplaced) { layoutMenus.popTo(0); activeShooterElement = null; }
        layoutMenus.invalidateControls();
        final ControlsProfile currentProfile;
        synchronized (this) {
            currentProfile = gyroProfile;
        }
        if (profileContentReplaced || !GyroBindingInspector.hasModifierBinding(currentProfile)) {
            gyroController.resetActivationState();
        }
    }

    public boolean isShowTouchscreenControls() {
        return showTouchscreenControls;
    }

    public void setShowTouchscreenControls(boolean showTouchscreenControls) {
        if (!showTouchscreenControls && this.showTouchscreenControls) { stopAllAutoRepeats(); layoutMenus.popTo(0); cancelTouchRouting(); }
        this.showTouchscreenControls = showTouchscreenControls;
    }

    public boolean isGyroAvailable() {
        return gyroController.isAvailable();
    }

    public boolean isGyroTiltAvailable() {
        return gyroController.isTiltAvailable();
    }

    public boolean isGyroActive() {
        return gyroActive;
    }

    /** Result of {@link #calibrateGyro}; vectors are null when that sensor was unavailable or failed. */
    public interface GyroCalibrationCallback {
        void onGyroCalibration(boolean ok, boolean moved, @androidx.annotation.Nullable float[] neutralUp,
                               @androidx.annotation.Nullable float[] bias);
    }

    /** Samples the current still pose (~0.85 s) as the gyro neutral; the callback runs on the main thread. */
    public boolean calibrateGyro(GyroCalibrationCallback callback) {
        return gyroController.startCalibration(result -> callback.onGyroCalibration(result.isOk(),
                result.status == GyroCalibrator.Status.MOVED, result.neutralUp, result.bias));
    }

    public boolean isGyroEnabled() {
        return gyroEnabled;
    }

    public synchronized boolean hasGyroControlAssigned(int activationMode) {
        ControlsProfile profile = gyroProfile;
        if (profile != null && !profile.isElementsLoaded() && getWidth() > 0 && getHeight() > 0) {
            profile.loadElements(this);
        }
        return GyroBindingInspector.hasUsableBinding(profile, activationMode);
    }

    public void setGyroSettings(GyroSettings settings) {
        if (settings == null) return;
        GyroSettings normalized = settings.normalized();
        gyroMode = normalized.getMode();
        gyroEnabled = gyroMode != GyroSettings.MODE_DISABLED;
        gyroController.setSettings(normalized);
    }

    public void setGyroModifierPressed(Object source, boolean pressed) {
        if (source != null) gyroController.setModifierPressed(source, pressed);
    }

    public void setGyroOverlaySuppressed(boolean suppressed) {
        if (suppressed) cancelTransientControls();
        gyroController.setOverlaySuppressed(suppressed);
    }

    public void setGyroGameplayActive(boolean active) {
        if (!active) cancelTransientControls();
        gyroController.setGameplayActive(active);
    }

    public void setGyroForeground(boolean foreground) {
        if (!foreground) cancelTransientControls();
        gyroController.setForeground(foreground);
    }

    private boolean usesQuadrants() {
        return separateGameSurface && showTouchscreenControls && profile != null && !editMode &&
                (shooterModeActive || containerShooterModeRuntime) && shooterModeConfig != null &&
                shooterModeConfig.getQuadrantsEnabled();
    }

    private void cancelTransientControls() {
        stopAllAutoRepeats();
        if (profile != null) {
            for (ControlElement element : profile.getElements()) {
                if (element.hasReleaseGesture() || (element.getType() == ControlElement.Type.MOUSE_WHEEL &&
                        element.getCurrentPointerId() >= 0)) element.cancelTouch();
            }
        }
        if (layoutMenus.depth() > 0 || modeLayers.hasTransientHolds() || radialMenuTouchActive || quadrantInput.active() || !zoneTapReleases.isEmpty()) cancelTouchRouting();
        else if (radialMenuListener != null) radialMenuListener.onRadialMenuInputCancelled();
    }

    @Override
    public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        if (!hasWindowFocus) cancelTransientControls();
    }

    public int getPrimaryColor() {
        return Color.argb((int)(overlayOpacity * 255), 255, 255, 255);
    }

    public int getSecondaryColor() {
        return Color.argb((int)(overlayOpacity * 255), 2, 119, 189);
    }

    private synchronized ControlElement intersectElement(float x, float y) {
        if (layoutMenus.current() != null && !layoutMenus.editingBounds().contains((int)x,(int)y)) return null;
        if (editMode && !multiSelecting && selectedElement != null && isInCurrentLayer(selectedElement) && selectedElement.containsPoint(x, y)) return selectedElement;
        if (profile != null) {
            for (ControlElement element : editingElements()) {
                if (isInCurrentLayer(element) && !isStickHiddenByShooterMode(element) && element.containsPoint(x, y)) return element;
            }
        }
        return null;
    }

    public Paint getPaint() {
        return paint;
    }

    public Path getPath() {
        return path;
    }

    public ColorFilter getColorFilter() {
        return colorFilter;
    }

    public TouchpadView getTouchpadView() {
        return touchpadView;
    }

    public void setTouchpadView(TouchpadView touchpadView) {
        this.touchpadView = touchpadView;
    }

    public void setPortraitMouseHoldListener(BiConsumer<Pointer.Button, Boolean> listener) {
        quadrantInput.setPortraitMouseHoldListener(listener);
    }

    public XServer getXServer() {
        return xServer;
    }

    public void setXServer(XServer xServer) {
        this.xServer = xServer;
        app.gamenative.actionbar.NavigationAutoRun.attachServer(xServer);
        app.gamenative.combat.CombatAssistController.attachServer(xServer);
        app.gamenative.actionbar.RaidMarks.attachServer(xServer);
        app.gamenative.actionbar.EnemyNameAtlas.attachServer(xServer);
        applyShooterMouseInputMode();
        createMouseMoveTimer();
    }

    public int getMaxWidth() {
        return (int)Mathf.roundTo(getWidth(), snappingSize);
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAllAutoRepeats();
        cancelTouchRouting();
        gyroController.onDetachedFromWindow();
        if (mouseMoveTimer != null)
            mouseMoveTimer.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        gyroController.onAttachedToWindow();
    }

    public int getMaxHeight() {
        return (int)Mathf.roundTo(getHeight(), snappingSize);
    }

    /**
     * In portrait the on-screen controls overlay the whole screen, but saved Y values stay relative
     * to the lower dock so existing layouts do not jump. 0 in landscape (the full view is the dock).
     */
    public void setLayoutOriginFraction(float fraction) {
        float value = Math.max(0f, Math.min(1f, fraction));
        if (layoutOriginFraction == value) return;
        layoutOriginFraction = value;
        if (profile != null && profile.isElementsLoaded()) {
            stopAllAutoRepeats();
            cancelTouchRouting();
            profile.loadElements(this);
        }
    }

    public float getLayoutOriginFraction() {
        return layoutOriginFraction;
    }

    public int getLayoutOriginY() {
        return (int)Mathf.roundTo(getHeight() * layoutOriginFraction, snappingSize);
    }

    public int getLayoutHeight() {
        return Math.max(getSnappingSize(), getMaxHeight() - getLayoutOriginY());
    }

    public int fromLayoutY(double y) {
        return getLayoutOriginY() + (int)(y * getLayoutHeight());
    }

    public float toLayoutY(int y) {
        int height = getLayoutHeight();
        return height == 0 ? 0f : (float)(y - getLayoutOriginY()) / height;
    }

    private void createMouseMoveTimer() {
        if (profile != null && mouseMoveTimer == null) {
            final float cursorSpeed = profile.getCursorSpeed();
            mouseMoveTimer = new Timer();
            mouseMoveTimer.schedule(new TimerTask() {
                @Override
                public void run() {
                    xServer.injectPointerMoveDelta((int)(mouseMoveOffset.x * 10 * cursorSpeed), (int)(mouseMoveOffset.y * 10 * cursorSpeed));
                }
            }, 0, 1000 / 60);
        }
    }

    private void processJoystickInput(ExternalController controller) {
        ExternalControllerBinding controllerBinding;
        final int[] axes = {MotionEvent.AXIS_X, MotionEvent.AXIS_Y, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ, MotionEvent.AXIS_HAT_X, MotionEvent.AXIS_HAT_Y};
        final float[] values = {controller.state.thumbLX, controller.state.thumbLY, controller.state.thumbRX, controller.state.thumbRY, controller.state.getDPadX(), controller.state.getDPadY()};

        for (byte i = 0; i < axes.length; i++) {
            if (Math.abs(values[i]) > ControlElement.STICK_DEAD_ZONE) {
                controllerBinding = controller.getControllerBinding(ExternalControllerBinding.getKeyCodeForAxis(axes[i], Mathf.sign(values[i])));
                if (controllerBinding != null) handleInputEvent(controllerBinding.getBindingCombo(), true, values[i]);
            }
            else {
                controllerBinding = controller.getControllerBinding(ExternalControllerBinding.getKeyCodeForAxis(axes[i], (byte) 1));
                if (controllerBinding != null) handleInputEvent(controllerBinding.getBindingCombo(), false, values[i]);
                controllerBinding = controller.getControllerBinding(ExternalControllerBinding.getKeyCodeForAxis(axes[i], (byte)-1));
                if (controllerBinding != null) handleInputEvent(controllerBinding.getBindingCombo(), false, values[i]);
            }
        }
    }

    // ========== Shooter Mode Methods ==========

    public boolean isShooterModeActive() {
        return shooterModeActive;
    }

    private ControlElement activeShooterElement;

    public void setShooterModeFromControl(ControlElement source, boolean active) {
        activeShooterElement = active ? source : null;
        setShooterModeActive(active);
    }
    public void setShooterModeActive(boolean active) {
        if (shooterModeActive != active) cancelTouchRouting();
        if (!active) {
            activeShooterElement = null;
            releaseAllShooterInputs();
        }
        this.shooterModeActive = active;
        if (!active) commitGamepadState();
        applyShooterMouseInputMode();
        invalidate();
    }

    public void setContainerShooterMode(boolean enabled) {
        if (containerShooterMode != enabled || containerShooterModeRuntime != enabled) {
            cancelTouchRouting();
        }
        this.containerShooterMode = enabled;
        this.containerShooterModeRuntime = enabled;
        if (!enabled && !shooterModeActive) {
            releaseAllShooterInputs();
            commitGamepadState();
        }
        applyShooterMouseInputMode();
        invalidate();
    }

    public void setLandscapeShooterCornersEnabled(boolean enabled) {
        landscapeShooterCornersEnabled = enabled;
    }

    public boolean isLandscapeJoystickZoneEditMode() {
        return landscapeJoystickZoneEditMode;
    }

    public void startLandscapeJoystickZoneEdit(ShooterModeConfig config) {
        joystickZoneEditor.setDensity(getResources().getDisplayMetrics().density);
        joystickZoneEditor.begin(config != null ? config : shooterModeConfig, getWidth(), getHeight());
        landscapeJoystickZoneEditMode = true;
        invalidate();
    }

    /**
     * @return edited rectangles, or null when the view never had a size (caller keeps its draft).
     */
    public LandscapeJoystickRect[] finishLandscapeJoystickZoneEdit() {
        joystickZoneEditor.ensureLaidOut(getWidth(), getHeight());
        LandscapeJoystickRect[] result = null;
        if (joystickZoneEditor.isLaidOut()) {
            result = new LandscapeJoystickRect[] {
                    joystickZoneEditor.leftFractions(getWidth(), getHeight()),
                    joystickZoneEditor.rightFractions(getWidth(), getHeight()),
            };
        }
        landscapeJoystickZoneEditMode = false;
        joystickZoneEditor.cancel();
        invalidate();
        return result;
    }

    public void cancelLandscapeJoystickZoneEdit() {
        landscapeJoystickZoneEditMode = false;
        joystickZoneEditor.cancel();
        invalidate();
    }

    public void setShooterModeConfig(ShooterModeConfig config) {
        releaseAllShooterInputs();
        commitGamepadState();
        this.shooterModeConfig = config != null ? config : ShooterModeConfig.fromJson("");
        applyShooterMouseInputMode();
        lookAccumX = 0;
        lookAccumY = 0;
        lookDeadzoneAccumX = 0;
        lookDeadzoneAccumY = 0;
        lookSmoothX = 0;
        lookSmoothY = 0;
        invalidate();
    }

    private void applyShooterMouseInputMode() {
        if (xServer == null || shooterModeConfig == null) return;
        boolean useWin32RelativeInput =
                (shooterModeActive || containerShooterModeRuntime)
                        && ShooterModeConfig.LOOK_MOUSE.equals(getResolvedShooterLookType())
                        && shooterModeConfig.getWin32RelativeMouseInput();
        xServer.setRelativeMouseMovement(useWin32RelativeInput);
    }

    public void setShooterModeConfigJson(String json) {
        setShooterModeConfig(ShooterModeConfig.fromJson(json));
    }

    public void setShowKeyboardCallback(Runnable callback) {
        this.showKeyboardCallback = callback;
    }

    public void setRadialMenuListener(RadialMenuListener listener) {
        if (radialMenuListener != listener && radialMenuTouchActive) {
            handleRadialMenuTouchUp(radialMenuTouchPointerId, false);
        }
        this.radialMenuListener = listener;
    }

    public void triggerShowKeyboard() {
        if (showKeyboardCallback != null) showKeyboardCallback.run();
    }

    public void setRadialMenuOpen(boolean open) {
        radialMenuOpen = open;
        if (open) {
            zoneTaps.suppressPendingTaps();
            quadrantInput.suppressPendingTaps();
        }
    }

    public void handleRadialMenuTouchDown(int pointerId, float x, float y, String menuId) {
        handleRadialMenuTouchDown(pointerId, x, y, menuId, y);
    }

    public void handleRadialMenuTouchDown(int pointerId, float x, float y, String menuId, float openerTop) {
        if (radialMenuTouchActive || radialMenuListener == null) return;
        if (radialMenuListener.onRadialMenuTouchStart(pointerId, x, y, menuId, openerTop)) {
            radialMenuTouchActive = true;
            radialMenuTouchPointerId = pointerId;
        }
    }

    public void handleRadialMenuTouchMove(int pointerId, float x, float y) {
        if (radialMenuTouchActive && pointerId == radialMenuTouchPointerId && radialMenuListener != null) {
            radialMenuListener.onRadialMenuTouchMove(pointerId, x, y);
        }
    }

    public void handleRadialMenuTouchUp(int pointerId, boolean commit) {
        if (!radialMenuTouchActive) return;
        if (radialMenuTouchPointerId != MotionEvent.INVALID_POINTER_ID && pointerId != radialMenuTouchPointerId) return;
        int finishedPointerId = radialMenuTouchPointerId;
        radialMenuTouchActive = false;
        radialMenuTouchPointerId = MotionEvent.INVALID_POINTER_ID;
        if (radialMenuListener != null) radialMenuListener.onRadialMenuTouchEnd(finishedPointerId, commit);
    }

    /** Check if a STICK element should be hidden because container shooter mode replaces it. */
    private boolean isStickHiddenByShooterMode(ControlElement element) {
        if (!containerShooterModeRuntime || !element.getParentCanvasId().isEmpty()) return false;
        if (element.getType() != ControlElement.Type.STICK) return false;
        Binding b0 = element.getBindingAt(0);
        return b0 == Binding.GAMEPAD_LEFT_THUMB_UP || b0 == Binding.GAMEPAD_RIGHT_THUMB_UP;
    }

    private ControlElement getShooterModeElement() {
        if (activeShooterElement != null) return activeShooterElement;
        if (profile != null) {
            for (ControlElement element : profile.canvasElements("")) {
                if (element.getType() == ControlElement.Type.SHOOTER_MODE) return element;
            }
        }
        return null;
    }

    private String getResolvedShooterMovementType() {
        if (containerShooterModeRuntime && shooterModeConfig != null) {
            return shooterModeConfig.getMovementType();
        }

        ControlElement smElement = getShooterModeElement();
        if (shooterModeActive && smElement != null) {
            return smElement.getShooterMovementType();
        }

        return shooterModeConfig != null ? shooterModeConfig.getMovementType() : "gamepad_left_stick";
    }

    private String getResolvedShooterLookType() {
        if (containerShooterModeRuntime && shooterModeConfig != null) {
            return shooterModeConfig.getLookType();
        }

        ControlElement smElement = getShooterModeElement();
        if (shooterModeActive && smElement != null) {
            return smElement.getShooterLookType();
        }

        return shooterModeConfig != null ? shooterModeConfig.getLookType() : "gamepad_right_stick";
    }

    private float getResolvedBaseLookSensitivity() {
        ControlElement smElement = getShooterModeElement();
        return smElement != null ? smElement.getShooterLookSensitivity() : 1.0f;
    }

    private float getProfileShooterJoystickSize() {
        ControlElement smElement = getShooterModeElement();
        return smElement != null ? smElement.getShooterJoystickSize() : 1.0f;
    }

    private float getResolvedMovementJoystickSize() {
        float configSize = shooterModeConfig != null ? shooterModeConfig.getMovementJoystickSize() : 1.0f;
        return getProfileShooterJoystickSize() * configSize;
    }

    private float getResolvedLookJoystickSize() {
        float configSize = shooterModeConfig != null ? shooterModeConfig.getLookJoystickSize() : 1.0f;
        return getProfileShooterJoystickSize() * configSize;
    }

    private float getMovementJoystickDeadzone() {
        return shooterModeConfig != null ? shooterModeConfig.getMovementJoystickDeadzone() : ShooterModeConfig.DEFAULT_ANALOG_STICK_DEADZONE;
    }

    private float getLookJoystickDeadzone() {
        return shooterModeConfig != null ? shooterModeConfig.getLookJoystickDeadzone() : ShooterModeConfig.DEFAULT_ANALOG_STICK_DEADZONE;
    }

    private float getMovementStickSensitivity() {
        return shooterModeConfig != null ? shooterModeConfig.getMovementStickSensitivity() : 1.0f;
    }


    private boolean isMovementFloatingJoystickBehavior() {
        return shooterModeConfig != null &&
                ShooterModeConfig.JOYSTICK_FLOATING.equals(shooterModeConfig.getMovementJoystickBehavior());
    }

    private boolean isLookFloatingJoystickBehavior() {
        return shooterModeConfig != null &&
                ShooterModeConfig.JOYSTICK_FLOATING.equals(shooterModeConfig.getLookJoystickBehavior());
    }

    private boolean isRuntimeToggleVisible() {
        return !splitHudMode && (shooterModeConfig == null || shooterModeConfig.getShowRuntimeToggle());
    }

    private float getJoystickOpacity() {
        if (shooterModeConfig != null && shooterModeConfig.getJoystickOpacity() > 0) {
            return shooterModeConfig.getJoystickOpacity();
        }
        return overlayOpacity;
    }

    private float applyJoystickDeadzone(float value, float deadzone) {
        float magnitude = Math.abs(value);
        if (magnitude <= deadzone) return 0;
        if (deadzone >= 1.0f) return 0;
        return ((magnitude - deadzone) / (1.0f - deadzone)) * Mathf.sign(value);
    }

    private float getStickOutputValue(float value, float deadzone, float sensitivity) {
        float adjustedValue = applyJoystickDeadzone(value, deadzone);
        return Mathf.clamp(adjustedValue * ControlElement.STICK_SENSITIVITY * sensitivity, -1, 1);
    }

    private int alphaForOpacity(float opacity, int maxAlpha) {
        return Mathf.clamp((int)(opacity * maxAlpha), 0, 255);
    }

    private boolean isFireButton(ControlElement element) {
        if (element.getType() != ControlElement.Type.BUTTON) return false;
        Binding binding = element.getBindingAt(0);
        return binding == Binding.MOUSE_LEFT_BUTTON || binding == Binding.MOUSE_RIGHT_BUTTON;
    }

    private Binding[] getJoystickBindings(String movementType) {
        switch (movementType) {
            case "arrow_keys":
                return new Binding[]{Binding.KEY_UP, Binding.KEY_RIGHT, Binding.KEY_DOWN, Binding.KEY_LEFT};
            case "gamepad_left_stick":
                return new Binding[]{Binding.GAMEPAD_LEFT_THUMB_UP, Binding.GAMEPAD_LEFT_THUMB_RIGHT,
                                     Binding.GAMEPAD_LEFT_THUMB_DOWN, Binding.GAMEPAD_LEFT_THUMB_LEFT};
            case "wasd":
            default:
                return new Binding[]{Binding.KEY_W, Binding.KEY_D, Binding.KEY_S, Binding.KEY_A};
        }
    }

    void releaseShooterJoystick() {
        if (joystickPointerId != -1) {
            Binding[] bindings = getJoystickBindings(getResolvedShooterMovementType());
            for (int i = 0; i < 4; i++) {
                if (joystickStates[i]) {
                    handleInputEvent(bindings[i], false);
                }
            }
            stickHaptics.release(joystickPointerId);
            joystickPointerId = -1;
            Arrays.fill(joystickStates, false);
            releaseShooterSprint();
            invalidate();
        }
    }

    private void releaseShooterLook() {
        if (lookPointerId != -1) {
            if (lookFireElement != null) {
                lookFireElement.handleTouchUp(lookPointerId);
                lookFireElement = null;
            }
            lookPointerId = -1;
            lookAccumX = 0;
            lookAccumY = 0;
            lookDeadzoneAccumX = 0;
            lookDeadzoneAccumY = 0;
            lookSmoothX = 0;
            lookSmoothY = 0;
        }
    }

    private void releasePendingButtonLook() {
        pendingButtonLooks.clear();
    }

    private void releasePendingButtonLook(int pointerId) {
        pendingButtonLooks.remove(pointerId);
    }

    private void releaseAllShooterInputs() {
        zoneTaps.clear();
        quadrantInput.cancel();
        for (Binding binding : zoneTapReleases.keySet().toArray(new Binding[0])) releaseZoneTap(binding);
        releaseShooterJoystick();
        releaseShooterLook();
        releaseRightJoystick();
        releasePendingButtonLook();
        releaseShooterSprint();
    }

    private void releaseZoneTap(Binding binding) {
        Runnable pending = zoneTapReleases.remove(binding);
        if (pending == null) return;
        removeCallbacks(pending);
        handleInputEvent(binding, false);
        commitGamepadStateIfNeeded(binding);
    }

    void pulseZoneTap(Binding binding) {
        if (binding == Binding.NONE) return;
        releaseZoneTap(binding);
        handleInputEvent(binding, true);
        // Match a real Space press across game frames. Other keyboard shortcuts
        // (especially the Num Lock autorun toggle) retain their original timing.
        if (binding.isKeyboard() && binding != Binding.KEY_SPACE) {
            handleInputEvent(binding, false);
        } else {
            // Hold jump and gamepad pulses long enough for the game to poll them.
            commitGamepadStateIfNeeded(binding);
            Runnable release = () -> releaseZoneTap(binding);
            zoneTapReleases.put(binding, release);
            postDelayed(release, SHOOTER_SPRINT_TAP_DURATION_MS);
        }
    }

    private Binding getShooterSprintBinding() {
        String bindingName = shooterModeConfig != null ? shooterModeConfig.getSprintBinding() : ShooterModeConfig.SPRINT_BINDING_SHIFT;
        Binding binding = Binding.fromString(bindingName);
        return binding != Binding.NONE ? binding : Binding.KEY_SHIFT_L;
    }

    private boolean isShooterSprintPressMode() {
        return shooterModeConfig != null && shooterModeConfig.getOuterRingSprintPressMode();
    }

    private void tapShooterSprintBinding() {
        Binding binding = getShooterSprintBinding();
        cancelPendingShooterSprintTap();
        handleInputEvent(binding, true);
        commitGamepadStateIfNeeded(binding);
        shooterSprintTapBinding = binding;
        postDelayed(shooterSprintTapReleaseRunnable, SHOOTER_SPRINT_TAP_DURATION_MS);
    }

    private void cancelPendingShooterSprintTap() {
        removeCallbacks(shooterSprintTapReleaseRunnable);
        releaseShooterSprintTap();
    }

    private void releaseShooterSprintTap() {
        Binding binding = shooterSprintTapBinding;
        if (binding == Binding.NONE) return;

        shooterSprintTapBinding = Binding.NONE;
        handleInputEvent(binding, false);
        commitGamepadStateIfNeeded(binding);
    }

    private void commitGamepadStateIfNeeded(Binding binding) {
        if (binding == null || !binding.isGamepad()) return;
        commitGamepadState();
    }

    private void commitGamepadState() {
        pendingTouchGamepadUpdate = false;
        if (xServer == null || profile == null) return;
        WinHandler winHandler = xServer.getWinHandler();
        if (winHandler != null) {
            GamepadState state = profile.getGamepadState();
            winHandler.sendGamepadState();
            winHandler.sendVirtualGamepadState(state);
        }
    }

    private void releaseShooterSprint() {
        cancelPendingShooterSprintTap();
        if (shooterSprintActive) {
            if (!isShooterSprintPressMode()) {
                handleInputEvent(getShooterSprintBinding(), false);
            }
            shooterSprintActive = false;
        }
    }

    private void updateShooterSprint(float deltaX, float deltaY) {
        if (shooterModeConfig == null || !shooterModeConfig.getOuterRingSprintEnabled()) {
            releaseShooterSprint();
            return;
        }

        float magnitude = (float)Math.sqrt(deltaX * deltaX + deltaY * deltaY);
        boolean shouldSprint = magnitude >= shooterModeConfig.getOuterRingSprintThreshold();
        if (shooterModeConfig.getOuterRingSprintPressMode()) {
            if (shouldSprint && !shooterSprintActive) {
                tapShooterSprintBinding();
            }
            shooterSprintActive = shouldSprint;
            return;
        }

        if (shouldSprint != shooterSprintActive) {
            handleInputEvent(getShooterSprintBinding(), shouldSprint);
            shooterSprintActive = shouldSprint;
        }
    }

    void releaseRightJoystick() {
        if (rightJoystickPointerId != -1) {
            Binding[] bindings = getRightJoystickBindings();
            for (int i = 0; i < 4; i++) {
                if (rightJoystickStates[i]) {
                    handleInputEvent(bindings[i], false);
                }
            }
            rightJoystickPointerId = -1;
            Arrays.fill(rightJoystickStates, false);
            invalidate();
        }
    }

    private Binding[] getRightJoystickBindings() {
        return new Binding[]{
            Binding.GAMEPAD_RIGHT_THUMB_UP, Binding.GAMEPAD_RIGHT_THUMB_RIGHT,
            Binding.GAMEPAD_RIGHT_THUMB_DOWN, Binding.GAMEPAD_RIGHT_THUMB_LEFT
        };
    }

    void handleRightJoystickMove(float x, float y) {
        float sizeMultiplier = getResolvedLookJoystickSize();
        float radius = snappingSize * 6 * sizeMultiplier;
        if (radius <= 0) return;

        float localX = x - rightJoystickCenterX;
        float localY = y - rightJoystickCenterY;

        float distance = (float)Math.sqrt(localX * localX + localY * localY);
        if (distance > radius) {
            float angle = (float)Math.atan2(localY, localX);
            localX = (float)(Math.cos(angle) * radius);
            localY = (float)(Math.sin(angle) * radius);
            if (isLookFloatingJoystickBehavior()) {
                rightJoystickCenterX = x - localX;
                rightJoystickCenterY = y - localY;
            }
        }

        rightJoystickCurrentX = rightJoystickCenterX + localX;
        rightJoystickCurrentY = rightJoystickCenterY + localY;

        float deltaX = Mathf.clamp(localX / radius, -1, 1);
        float deltaY = Mathf.clamp(localY / radius, -1, 1);

        Binding[] bindings = getRightJoystickBindings();

        float deadzoneX = getLookJoystickDeadzone();
        float deadzoneY = shooterModeConfig == null ? deadzoneX : shooterModeConfig.getLookJoystickDeadzoneY();
        float sensitivityX = shooterModeConfig == null ? 1.0f : shooterModeConfig.getLookStickSensitivityX();
        float sensitivityY = shooterModeConfig == null ? 1.0f : shooterModeConfig.getLookStickSensitivityY();

        for (int i = 0; i < 4; i++) {
            boolean horizontal = i == 1 || i == 3;
            float value = getStickOutputValue(horizontal ? deltaX : deltaY, horizontal ? deadzoneX : deadzoneY,
                    horizontal ? sensitivityX : sensitivityY);
            handleInputEvent(bindings[i], true, value);
            rightJoystickStates[i] = true;
        }
        invalidate();
    }

    private void drawDynamicJoystick(Canvas canvas, float centerX, float centerY, float currentX, float currentY, float sizeMultiplier) {
        float radius = snappingSize * 6 * sizeMultiplier;
        float strokeWidth = snappingSize * 0.25f;
        int primaryColor = getPrimaryColor();
        float opacity = getJoystickOpacity();

        paint.setColor(ColorUtils.setAlphaComponent(primaryColor, alphaForOpacity(opacity, 255)));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(strokeWidth);
        canvas.drawCircle(centerX, centerY, radius, paint);

        float thumbRadius = snappingSize * 3.5f * sizeMultiplier;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.setAlphaComponent(primaryColor, alphaForOpacity(opacity, 50)));
        canvas.drawCircle(currentX, currentY, thumbRadius, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(ColorUtils.setAlphaComponent(primaryColor, alphaForOpacity(opacity, 255)));
        canvas.drawCircle(currentX, currentY, thumbRadius + strokeWidth * 0.5f, paint);
    }

    /** Get the bounding rect for the container shooter mode toggle button at top center. */
    private android.graphics.RectF getToggleButtonRect() {
        float btnW = snappingSize * 12;
        float btnH = snappingSize * 4;
        float cx = getWidth() / 2f;
        return new android.graphics.RectF(cx - btnW / 2, snappingSize * 0.5f, cx + btnW / 2, snappingSize * 0.5f + btnH);
    }

    private void drawContainerShooterToggle(Canvas canvas) {
        android.graphics.RectF rect = getToggleButtonRect();
        float radius = snappingSize * 0.5f;
        int primaryColor = getPrimaryColor();

        // Background
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ColorUtils.setAlphaComponent(containerShooterModeRuntime ? 0xFF0277BD : 0xFF616161,
                        (int)(overlayOpacity * 200)));
        canvas.drawRoundRect(rect, radius, radius, paint);

        // Border
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(snappingSize * 0.125f);
        paint.setColor(primaryColor);
        canvas.drawRoundRect(rect, radius, radius, paint);

        // Text
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(primaryColor);
        paint.setTextSize(snappingSize * 1.8f);
        paint.setTextAlign(Paint.Align.CENTER);
        float textY = rect.centerY() - (paint.descent() + paint.ascent()) * 0.5f;
        String label = getContext().getString(containerShooterModeRuntime
                ? app.gamenative.R.string.shooter_mode_on
                : app.gamenative.R.string.shooter_mode_off);
        canvas.drawText(label, rect.centerX(), textY, paint);
    }

    void handleShooterJoystickMove(float x, float y) {
        float joystickSizeMultiplier = getResolvedMovementJoystickSize();
        String movementType = getResolvedShooterMovementType();
        float radius = snappingSize * 6 * joystickSizeMultiplier;
        if (radius <= 0) return;

        float localX = x - joystickCenterX;
        float localY = y - joystickCenterY;

        float distance = (float)Math.sqrt(localX * localX + localY * localY);
        if (distance > radius) {
            float angle = (float)Math.atan2(localY, localX);
            localX = (float)(Math.cos(angle) * radius);
            localY = (float)(Math.sin(angle) * radius);
            if (isMovementFloatingJoystickBehavior()) {
                joystickCenterX = x - localX;
                joystickCenterY = y - localY;
            }
        }

        joystickCurrentX = joystickCenterX + localX;
        joystickCurrentY = joystickCenterY + localY;

        float deltaX = Mathf.clamp(localX / radius, -1, 1);
        float deltaY = Mathf.clamp(localY / radius, -1, 1);
        stickHaptics.move(joystickPointerId, deltaX, deltaY);

        Binding[] bindings = getJoystickBindings(movementType);

        float analogDeadzone = getMovementJoystickDeadzone();
        float digitalDeadzone = ControlElement.STICK_DEAD_ZONE;
        float sensitivity = getMovementStickSensitivity();
        boolean[] newStates = {
            deltaY <= -digitalDeadzone,   // up
            deltaX >= digitalDeadzone,    // right
            deltaY >= digitalDeadzone,    // down
            deltaX <= -digitalDeadzone    // left
        };

        for (int i = 0; i < 4; i++) {
            float value = (i == 1 || i == 3) ? deltaX : deltaY;
            if (bindings[i].isGamepad()) {
                value = getStickOutputValue(value, analogDeadzone, sensitivity);
                handleInputEvent(bindings[i], true, value);
                joystickStates[i] = true;
            } else {
                if (newStates[i] != joystickStates[i]) {
                    handleInputEvent(bindings[i], newStates[i]);
                    joystickStates[i] = newStates[i];
                }
            }
        }

        updateShooterSprint(deltaX, deltaY);
        invalidate();
    }

    private void drawShooterJoystick(Canvas canvas) {
        float joystickSizeMultiplier = getResolvedMovementJoystickSize();
        drawDynamicJoystick(canvas, joystickCenterX, joystickCenterY, joystickCurrentX, joystickCurrentY, joystickSizeMultiplier);
    }


    /**
     * @return 0 left, 1 right, -1 outside / disabled side (pass through)
     */
    private int landscapeJoystickZoneHit(float x, float y) {
        if (!landscapeShooterCornersEnabled) {
            return isLeftSideTouch(x) ? 0 : 1;
        }
        boolean hitLeft = LandscapeShooterCorners.sideEnabled(true, shooterModeConfig)
                && LandscapeShooterCorners.contains(
                        x, y, LandscapeShooterCorners.resolve(getWidth(), getHeight(), true, shooterModeConfig));
        boolean hitRight = LandscapeShooterCorners.sideEnabled(false, shooterModeConfig)
                && LandscapeShooterCorners.contains(
                        x, y, LandscapeShooterCorners.resolve(getWidth(), getHeight(), false, shooterModeConfig));
        if (hitLeft && hitRight) {
            android.graphics.RectF leftRect =
                    LandscapeShooterCorners.resolve(getWidth(), getHeight(), true, shooterModeConfig);
            android.graphics.RectF rightRect =
                    LandscapeShooterCorners.resolve(getWidth(), getHeight(), false, shooterModeConfig);
            float dl = (x - leftRect.centerX()) * (x - leftRect.centerX())
                    + (y - leftRect.centerY()) * (y - leftRect.centerY());
            float dr = (x - rightRect.centerX()) * (x - rightRect.centerX())
                    + (y - rightRect.centerY()) * (y - rightRect.centerY());
            return dl <= dr ? 0 : 1;
        }
        if (hitLeft) return 0;
        if (hitRight) return 1;
        return -1;
    }

    private boolean isLeftSideTouch(float x) {
        float split = shooterModeConfig != null ? shooterModeConfig.getMovementZoneSplit() : 0.5f;
        return x < getWidth() * split;
    }

    private boolean shouldUseRightJoystickLook() {
        return "gamepad_right_stick".equals(getResolvedShooterLookType());
    }

    boolean startShooterJoystickPointer(int pointerId, float x, float y) {
        if (joystickPointerId != -1) return false;

        joystickPointerId = pointerId;
        joystickCenterX = x;
        joystickCenterY = y;
        joystickCurrentX = x;
        joystickCurrentY = y;
        invalidate();
        return true;
    }

    boolean startRightJoystickPointer(int pointerId, float x, float y) {
        if (rightJoystickPointerId != -1) return false;

        rightJoystickPointerId = pointerId;
        rightJoystickCenterX = x;
        rightJoystickCenterY = y;
        rightJoystickCurrentX = x;
        rightJoystickCurrentY = y;
        invalidate();
        return true;
    }

    private boolean startShooterLookPointer(int pointerId, float x, float y, ControlElement fireElement) {
        if (lookPointerId != -1) return false;

        lookPointerId = pointerId;
        lookLastX = x;
        lookLastY = y;
        lookAccumX = 0;
        lookAccumY = 0;
        lookDeadzoneAccumX = 0;
        lookDeadzoneAccumY = 0;
        lookSmoothX = 0;
        lookSmoothY = 0;
        lookFireElement = fireElement;
        return true;
    }

    private boolean startRightSideShooterPointer(int pointerId, float x, float y, ControlElement fireElement) {
        if (shouldUseRightJoystickLook()) {
            return startRightJoystickPointer(pointerId, x, y);
        }
        return startShooterLookPointer(pointerId, x, y, fireElement);
    }

    private void startPendingButtonLookPointer(int pointerId, float x, float y, ControlElement fireElement) {
        if (shooterModeConfig == null || !shooterModeConfig.getButtonLookThroughEnabled()) return;

        int threshold = shooterModeConfig.getButtonLookThroughDragThreshold();
        if (threshold <= 0) {
            if (isLeftSideTouch(x)) startShooterJoystickPointer(pointerId, x, y);
            else startRightSideShooterPointer(pointerId, x, y, fireElement);
            return;
        }

        if (pendingButtonLooks.get(pointerId) != null) return;
        pendingButtonLooks.put(pointerId, new PendingButtonLook(x, y, fireElement, isLeftSideTouch(x)));
    }

    private boolean handlePendingButtonLookMove(int pointerId, float x, float y) {
        PendingButtonLook pending = pendingButtonLooks.get(pointerId);
        if (pending == null) return false;

        float dx = x - pending.startX;
        float dy = y - pending.startY;
        float threshold = shooterModeConfig != null ? shooterModeConfig.getButtonLookThroughDragThreshold() : 0;
        if (dx * dx + dy * dy < threshold * threshold) {
            return true;
        }

        releasePendingButtonLook(pointerId);

        boolean started = pending.leftSide
                ? startShooterJoystickPointer(pointerId, pending.startX, pending.startY)
                : startRightSideShooterPointer(pointerId, pending.startX, pending.startY, pending.element);

        if (started) {
            return handleShooterTouchMovePointer(pointerId, x, y);
        }
        return true;
    }

    private boolean handleShooterTouchDown(int pointerId, float x, float y, boolean allowButtonLookThrough, long eventTime) {
        boolean handled = false;
        boolean overControl = false;

        // Check container shooter mode toggle button first
        if (containerShooterMode && isRuntimeToggleVisible()) {
            android.graphics.RectF toggleRect = getToggleButtonRect();
            if (toggleRect.contains(x, y)) {
                cancelTouchRouting();
                containerShooterModeRuntime = !containerShooterModeRuntime;
                if (!containerShooterModeRuntime) {
                    releaseAllShooterInputs();
                    commitGamepadState();
                }
                applyShooterMouseInputMode();
                controlPressHaptic();
                invalidate();
                return true;
            }
        }

        // If runtime is off (and no SHOOTER_MODE element active), only the toggle button above should handle
        if (!shooterModeActive && !containerShooterModeRuntime) {
            return false;
        }

        for (ControlElement element : profile.canvasElements("")) {
            // Skip hidden sticks in container shooter mode
            if (!showTouchscreenControls || !isInCurrentLayer(element) || isStickHiddenByShooterMode(element)
                    || element.getType() == ControlElement.Type.MODE_SHIFT) continue;
            overControl |= element.containsPoint(x, y);
            if (element.handleTouchDown(pointerId, x, y)) {
                controlPressHaptic(element);
                handled = true;
                if (allowButtonLookThrough
                        && element.getType() == ControlElement.Type.BUTTON
                        && element.isShooterLookThrough()) {
                    startPendingButtonLookPointer(pointerId, x, y, element);
                }
                break;
            }
        }
        if (!handled) {
            // Portrait ICV is a full-screen overlay so buttons can sit on the game, but
            // the shooter dock (quadrants / left-right zones) stays in the lower block.
            // Empty upper-half taps must fall through to the canvas.
            if (y < getLayoutOriginY()) return false;
            if (usesQuadrants()) {
                if (!overControl) {
                    int index = ShooterQuadrantInput.index(x, y, getWidth(), getLayoutOriginY(), getHeight());
                    quadrantInput.down(pointerId, x, y, eventTime, index, shooterModeConfig.getQuadrants().get(index), !radialMenuOpen);
                }
                return true;
            }
            int zone = landscapeJoystickZoneHit(x, y);
            if (zone < 0) {
                return false; // outside active landscape joystick rect — pass through to touchpad
            }
            boolean left = zone == 0;
            if (left) {
                handled = startShooterJoystickPointer(pointerId, x, y);
            } else {
                handled = startRightSideShooterPointer(pointerId, x, y, null);
            }
            if (handled && !overControl && shooterModeConfig != null) {
                String singleName = left ? shooterModeConfig.getLeftTapBinding() : shooterModeConfig.getRightTapBinding();
                String doubleName = left ? shooterModeConfig.getLeftDoubleTapBinding() : shooterModeConfig.getRightDoubleTapBinding();
                zoneTaps.start(pointerId, x, y, eventTime, left ? 0 : 1,
                        Binding.fromString(singleName), Binding.fromString(doubleName));
                if (radialMenuOpen) zoneTaps.suppressPendingTaps();
            }
        }
        return handled;
    }

    private boolean handleShooterTouchMovePointer(int pid, float x, float y) {
        if (handlePendingButtonLookMove(pid, x, y)) {
            return true;
        }
        if (pid == joystickPointerId) {
            handleShooterJoystickMove(x, y);
            return true;
        }
        if (pid == rightJoystickPointerId) {
            handleRightJoystickMove(x, y);
            return true;
        }
        if (pid == lookPointerId) {
            float rawDx = x - lookLastX;
            float rawDy = y - lookLastY;
            lookLastX = x;
            lookLastY = y;

            float dx = rawDx;
            float dy = rawDy;
            float lookDeadzone = shooterModeConfig != null ? shooterModeConfig.getLookDeadzone() : 0;
            if (lookDeadzone > 0) {
                lookDeadzoneAccumX += rawDx;
                lookDeadzoneAccumY += rawDy;
                if (lookDeadzoneAccumX * lookDeadzoneAccumX + lookDeadzoneAccumY * lookDeadzoneAccumY <
                        lookDeadzone * lookDeadzone) {
                    return true;
                }
                dx = lookDeadzoneAccumX;
                dy = lookDeadzoneAccumY;
                lookDeadzoneAccumX = 0;
                lookDeadzoneAccumY = 0;
            }

            float baseSensitivity = getResolvedBaseLookSensitivity();
            float sensitivityX = shooterModeConfig != null ? shooterModeConfig.getLookSensitivityX() : 1.0f;
            float sensitivityY = shooterModeConfig != null ? shooterModeConfig.getLookSensitivityY() : 1.0f;
            float scaledDx = dx * baseSensitivity * sensitivityX;
            float scaledDy = dy * baseSensitivity * sensitivityY;
            float accelerationMultiplier = getMouseLookAccelerationMultiplier(dx, dy);
            scaledDx *= accelerationMultiplier;
            scaledDy *= accelerationMultiplier;
            if (shooterModeConfig != null && shooterModeConfig.getInvertLookY()) {
                scaledDy = -scaledDy;
            }

            float smoothing = shooterModeConfig != null ? shooterModeConfig.getLookSmoothing() : 0;
            if (smoothing > 0) {
                lookSmoothX = lookSmoothX * smoothing + scaledDx * (1.0f - smoothing);
                lookSmoothY = lookSmoothY * smoothing + scaledDy * (1.0f - smoothing);
                scaledDx = lookSmoothX;
                scaledDy = lookSmoothY;
            }

            lookAccumX += scaledDx;
            lookAccumY += scaledDy;
            int moveX = (int)lookAccumX;
            int moveY = (int)lookAccumY;
            lookAccumX -= moveX;
            lookAccumY -= moveY;
            if (moveX != 0 || moveY != 0) {
                if (xServer.isRelativeMouseMovement()) {
                    xServer.getWinHandler().mouseEvent(MouseEventFlags.MOVE, moveX, moveY, 0);
                } else {
                    xServer.injectPointerMoveDelta(moveX, moveY);
                }
            }
            return true;
        }
        return false;
    }

    private float getMouseLookAccelerationMultiplier(float dx, float dy) {
        if (shooterModeConfig == null || !shooterModeConfig.getMouseAccelerationEnabled()) {
            return 1.0f;
        }

        float speed = (float)Math.sqrt(dx * dx + dy * dy);
        float maxMultiplier = shooterModeConfig.getMouseAccelerationMaxMultiplier();
        if (maxMultiplier <= 1.0f) return 1.0f;

        float multiplier = 1.0f + (speed / 24.0f) * shooterModeConfig.getMouseAccelerationStrength();
        return Mathf.clamp(multiplier, 1.0f, maxMultiplier);
    }

    // ========== End Shooter Mode Methods ==========

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        if (!editMode && profile != null) {
            ExternalController controller = profile.getController(event.getDeviceId());
            if (controller != null && controller.updateStateFromMotionEvent(event)) {
                ExternalControllerBinding controllerBinding;
                controllerBinding = controller.getControllerBinding(KeyEvent.KEYCODE_BUTTON_L2);
                if (controllerBinding != null) handleInputEvent(controllerBinding.getBindingCombo(), controller.state.isPressed(ExternalController.IDX_BUTTON_L2));

                controllerBinding = controller.getControllerBinding(KeyEvent.KEYCODE_BUTTON_R2);
                if (controllerBinding != null) handleInputEvent(controllerBinding.getBindingCombo(), controller.state.isPressed(ExternalController.IDX_BUTTON_R2));

                processJoystickInput(controller);
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (landscapeJoystickZoneEditMode && getWidth() > 0 && getHeight() > 0) {
            joystickZoneEditor.ensureLaidOut(getWidth(), getHeight());
            boolean handled = joystickZoneEditor.onTouch(event, getWidth(), getHeight());
            invalidate();
            return handled;
        }
        if (editMode && readyToDraw && multiSelecting) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                ControlElement button = intersectElement(event.getX(), event.getY());
                if (isBatchButton(button)) toggleButtonSelection(button);
            }
            return true;
        }
        if (editMode && readyToDraw) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN: {
                    float x = event.getX();
                    float y = event.getY();

                    ControlElement element = intersectElement(x, y);
                    moveCursor = true;
                    if (element != null) {
                        offsetX = x - element.getX();
                        offsetY = y - element.getY();
                        moveCursor = false;
                    }

                    selectElement(element);
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (selectedElement != null) {
                        moveSelectedElement(event.getX() - offsetX, event.getY() - offsetY);
                        invalidate();
                    }
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    clearEditorSnap();
                    if (selectedElement != null && profile != null) profile.save();
                    if (moveCursor) cursor.set((int)Mathf.roundTo(event.getX(), snappingSize), (int)Mathf.roundTo(event.getY(), snappingSize));
                    invalidate();
                    break;
                }
            }
        }

        if (!editMode && profile != null) {
            int actionIndex = event.getActionIndex();
            int pointerId = event.getPointerId(actionIndex);
            int actionMasked = event.getActionMasked();
            // A nameplate-number DOWN is accepted by the unhandled listener, but MOVE/UP must
            // be forwarded too: otherwise the hit view consumes the tap and never fires onSelect.
            if (unhandledPointerId >= 0 && unhandledTouchListener != null &&
                    (actionMasked == MotionEvent.ACTION_MOVE || actionMasked == MotionEvent.ACTION_UP ||
                            actionMasked == MotionEvent.ACTION_POINTER_UP || actionMasked == MotionEvent.ACTION_CANCEL)) {
                boolean ours = actionMasked == MotionEvent.ACTION_MOVE || actionMasked == MotionEvent.ACTION_CANCEL
                        || pointerId == unhandledPointerId;
                if (ours) {
                    unhandledTouchListener.onUnhandledTouch(event);
                    if (actionMasked != MotionEvent.ACTION_MOVE) unhandledPointerId = -1;
                    if (pendingTouchGamepadUpdate) commitGamepadState();
                    return true;
                }
            }
            boolean handled = false;
            boolean consumedDown = false;
            boolean touchscreenMode = touchpadView.isTouchscreenMode();
            if (touchscreenMode && lookThroughPointerState.isActive()) {
                cancelTouchRouting();
            }

            if (actionMasked == MotionEvent.ACTION_MOVE || actionMasked == MotionEvent.ACTION_UP ||
                    actionMasked == MotionEvent.ACTION_POINTER_UP) {
                for (ControlElement element : layoutMenus.inputTargets()) {
                    if (!element.hasReleaseGesture() || element.getCurrentPointerId() == -1) continue;
                    int i = event.findPointerIndex(element.getCurrentPointerId());
                    if (i < 0) continue;
                    int id = event.getPointerId(i);
                    for (int h = 0; h < event.getHistorySize(); h++) {
                        element.cancelReleaseOutside(id, event.getHistoricalX(i, h), event.getHistoricalY(i, h));
                    }
                    element.cancelReleaseOutside(id, event.getX(i), event.getY(i));
                }
            }
            switch (actionMasked) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN: {
                    float x = event.getX(actionIndex);
                    float y = event.getY(actionIndex);

                    if (showTouchscreenControls && layoutMenus.down(pointerId, x, y)) { consumedDown = true; break; }
                    if (showTouchscreenControls && captureMenuOrMode(pointerId, x, y, profile.canvasElements(""))) { consumedDown = true; break; }

                    // Shooter mode intercept (use containerShooterMode so toggle button is always reachable)
                    if ((shooterModeActive || containerShooterMode)
                            && handleShooterTouchDown(pointerId, x, y, !touchscreenMode, event.getEventTime())) {
                        consumedDown = true;
                        break;
                    }

                    touchpadView.setPointerButtonLeftEnabled(true);
                    touchpadView.setPointerButtonRightEnabled(true);
                    boolean lookThroughCandidate = false;
                    for (ControlElement element : profile.canvasElements("")) {
                        if (!showTouchscreenControls || !isInCurrentLayer(element) || isStickHiddenByShooterMode(element)
                                || element.getType() == ControlElement.Type.MODE_SHIFT) continue;
                        if (element.handleTouchDown(pointerId, x, y)) {
                            controlPressHaptic(element);
                            handled = true;
                            consumedDown = true;
                            if (event.getToolType(actionIndex) == MotionEvent.TOOL_TYPE_FINGER
                                    && element.getType() == ControlElement.Type.BUTTON
                                    && !touchscreenMode
                                    && element.isLookThrough()) {
                                lookThroughCandidate = true;
                            }
                        }
                        if (element.getBindingAt(0) == Binding.MOUSE_LEFT_BUTTON) {
                            touchpadView.setPointerButtonLeftEnabled(false);
                        }
                        if (element.getBindingAt(0) == Binding.MOUSE_RIGHT_BUTTON) {
                            touchpadView.setPointerButtonRightEnabled(false);
                        }
                    }
                    if (lookThroughCandidate) {
                        lookThroughPointerState.tryStart(
                                pointerId,
                                x,
                                y,
                                touchpadPointers.hasPointers()
                        );
                    }
                    if (!handled) {
                        if (!separateGameSurface && !lookThroughPointerState.isActive()) {
                            touchpadPointers.down(touchpadView, event);
                        }
                    }
                    break;
                }
                case MotionEvent.ACTION_MOVE: {
                    for (byte i = 0, count = (byte)event.getPointerCount(); i < count; i++) {
                        float x = event.getX(i);
                        float y = event.getY(i);

                        // A finger sliding toward a button's lock badge must not also drag the camera or menus.
                        if (trackAutoRepeatPointers(event.getPointerId(i), x, y)) continue;
                        if (layoutMenus.move(event.getPointerId(i), x, y)) continue;
                        // Shooter mode intercept per pointer
                        if (shooterModeActive || containerShooterModeRuntime) {
                            int pid = event.getPointerId(i);
                            if (quadrantInput.tracks(pid)) {
                                for (int h = 0; h < event.getHistorySize(); h++)
                                    quadrantInput.move(pid, event.getHistoricalX(i, h), event.getHistoricalY(i, h), event.getHistoricalEventTime(h));
                                quadrantInput.move(pid, x, y, event.getEventTime());
                                continue;
                            }
                            if (zoneTaps.tracks(pid)) {
                                for (int h = 0; h < event.getHistorySize(); h++)
                                    zoneTaps.move(pid, event.getHistoricalX(i, h), event.getHistoricalY(i, h), lookThroughTouchSlop);
                                zoneTaps.move(pid, x, y, lookThroughTouchSlop);
                                // Within tap slop this contact owns only the tap, even if Android reports MOVE.
                                if (zoneTaps.tracks(pid)) continue;
                            }
                            if (handleShooterTouchMovePointer(pid, x, y)) continue;
                            // Non-intercepted pointer in shooter mode: try elements with correct ID
                            handled = false;
                            for (ControlElement element : layoutMenus.inputTargets()) {
                                if (element.handleTouchMove(pid, x, y)) handled = true;
                            }
                            continue;
                        }

                        handled = false;
                        int pid = event.getPointerId(i);
                        for (ControlElement element : layoutMenus.inputTargets()) {
                            if (element.handleTouchMove(pid, x, y)) handled = true;
                        }
                        if (lookThroughPointerState.owns(pid)) {
                            LookThroughPointerState.Delta delta = lookThroughPointerState.move(
                                    pid,
                                    x,
                                    y,
                                    lookThroughTouchSlop
                            );
                            if (delta != null) {
                                touchpadView.movePointerFromLookThrough(delta.x, delta.y);
                            }
                        }
                    }
                    // Always forward owned background fingers, including landscape Forever with
                    // shooter corners on: empty-area downs register with the router, and MOVE must
                    // keep reaching the classic touchpad (relative motion + long-press click-drag).
                    touchpadPointers.move(touchpadView, event);
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (actionMasked == MotionEvent.ACTION_CANCEL) {
                        cancelTouchRouting();
                        handled = true;
                        break;
                    }
                    if (layoutMenus.up(pointerId, event.getX(actionIndex), event.getY(actionIndex),
                            (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0)) break;
                    if (quadrantInput.tracks(pointerId)) {
                        quadrantInput.finish(pointerId, event.getX(actionIndex), event.getY(actionIndex), event.getEventTime(),
                                (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0);
                        break;
                    }
                    if (modePointers.get(pointerId) != null) {
                        ControlLayer previous = modeLayers.active();
                        modePointers.remove(pointerId);
                        modeLayers.releaseTouch(pointerId);
                        onLayerChanged(previous);
                        invalidate();
                        break;
                    }
                    if ((event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                        // Android can reject just one pointer (e.g. palm detection) during a multi-touch stream.
                        for (ControlElement element : layoutMenus.inputTargets()) {
                            if (element.getCurrentPointerId() == pointerId) element.cancelTouch();
                        }
                    } else {
                        // The final UP can carry a newer position than the last MOVE.
                        handleRadialMenuTouchMove(pointerId, event.getX(actionIndex), event.getY(actionIndex));
                        trackAutoRepeatPointers(pointerId, event.getX(actionIndex), event.getY(actionIndex));
                    }
                    // Shooter mode intercept
                    if (shooterModeActive || containerShooterModeRuntime) {
                        if (pendingButtonLooks.get(pointerId) != null) {
                            releasePendingButtonLook(pointerId);
                            handled = true;
                        }
                        if (pointerId == joystickPointerId) {
                            releaseShooterJoystick();
                            handled = true;
                        }
                        if (pointerId == rightJoystickPointerId) {
                            releaseRightJoystick();
                            handled = true;
                        }
                        if (pointerId == lookPointerId) {
                            releaseShooterLook();
                            handled = true;
                        }
                        boolean canceled = (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0;
                        Binding zoneTap = zoneTaps.finish(pointerId, event.getX(actionIndex), event.getY(actionIndex),
                                event.getEventTime(), lookThroughTouchSlop, canceled);
                        if (zoneTap != Binding.NONE) performTapHaptic();
                        pulseZoneTap(zoneTap);
                    }
                    for (ControlElement element : layoutMenus.inputTargets()) {
                        if (element.usesTouchpadSurface()) {
                            handled |= element.finishNotebookTouch(pointerId, event.getX(actionIndex), event.getY(actionIndex),
                                    (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0);
                        } else if (element.handleTouchUp(pointerId)) handled = true;
                    }
                    touchpadPointers.up(touchpadView, event);
                    lookThroughPointerState.release(pointerId);
                    break;
            }

            if (pendingTouchGamepadUpdate) commitGamepadState();
            if (!editMode &&
                    (actionMasked == MotionEvent.ACTION_DOWN || actionMasked == MotionEvent.ACTION_POINTER_DOWN) &&
                    !consumedDown) {
                if (unhandledTouchListener != null && unhandledTouchListener.onUnhandledTouch(event)) {
                    unhandledPointerId = pointerId;
                    return true;
                }
                unhandledPointerId = -1;
                if (separateGameSurface) return false;
            }
        }
        return true;
    }

    public boolean onKeyEvent(KeyEvent event) {
        if (profile != null && event.getRepeatCount() == 0) {
            ExternalController controller = profile.getController(event.getDeviceId());
            if (controller != null) {
                ExternalControllerBinding controllerBinding = controller.getControllerBinding(event.getKeyCode());
                if (controllerBinding != null) {
                    int action = event.getAction();
                    if (action == KeyEvent.ACTION_DOWN) {
                        handleInputEvent(controllerBinding.getBindingCombo(), true);
                    }
                    else if (action == KeyEvent.ACTION_UP) {
                        handleInputEvent(controllerBinding.getBindingCombo(), false);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    public void handleInputEvent(Binding binding, boolean isActionDown) {
        handleInputEvent(binding, isActionDown, 0, binding);
    }

    public void handleInputEvent(BindingCombo bindingCombo, boolean isActionDown) {
        handleInputEvent(bindingCombo, isActionDown, 0, bindingCombo);
    }

    public void handleInputEvent(BindingCombo bindingCombo, boolean isActionDown, float offset) {
        handleInputEvent(bindingCombo, isActionDown, offset, bindingCombo);
    }

    public void handleInputEvent(BindingCombo bindingCombo, boolean isActionDown, float offset, Object source) {
        if (bindingCombo == null || bindingCombo.isEmpty()) return;
        if (bindingCombo.isSequence()) {
            if (isActionDown) {
                if (activeSequenceOwners.add(source)) performBindingSequence(bindingCombo, offset, source);
            }
            else {
                activeSequenceOwners.remove(source);
            }
            return;
        }

        if (isActionDown) {
            for (Binding binding : bindingCombo.getBindings()) {
                handleInputEvent(binding, true, offset, source);
            }
        }
        else {
            java.util.List<Binding> bindings = bindingCombo.getBindings();
            for (int i = bindings.size() - 1; i >= 0; i--) {
                handleInputEvent(bindings.get(i), false, offset, source);
            }
        }
    }

    private void performBindingSequence(BindingCombo bindingCombo, float offset, Object owner) {
        final int pressDurationMs = Math.min(
                SEQUENCE_PRESS_MS,
                Math.max(1, bindingCombo.getSequenceDelayMs() - 1));
        long delay = 0;
        for (Binding binding : bindingCombo.getBindings()) {
            final Object sequenceSource = new Object();
            sequenceStepOwners.put(sequenceSource, owner);
            postDelayed(() -> {
                if (!sequenceStepOwners.containsKey(sequenceSource)) return;
                handleInputEvent(binding, true, offset, sequenceSource);
                activeSequenceBindings.merge(binding, 1, Integer::sum);
                activeSequenceSources.put(sequenceSource, binding);
                commitGamepadStateIfNeeded(binding);
                postDelayed(() -> {
                    if (sequenceStepOwners.remove(sequenceSource) == null) return;
                    releaseActiveSequenceBinding(binding, sequenceSource);
                }, pressDurationMs);
            }, delay);
            delay += bindingCombo.getSequenceDelayMs();
        }
    }

    private void releaseActiveSequenceBinding(Binding binding, Object source) {
        Integer count = activeSequenceBindings.get(binding);
        if (count == null) return;
        activeSequenceSources.remove(source);
        if (binding == Binding.GYRO_MODIFIER) {
            handleInputEvent(binding, false, 0, source);
        }
        if (count > 1) {
            activeSequenceBindings.put(binding, count - 1);
            return;
        }
        activeSequenceBindings.remove(binding);
        if (binding != Binding.GYRO_MODIFIER) handleInputEvent(binding, false, 0, source);
        commitGamepadStateIfNeeded(binding);
    }

    public void cancelBindingSequenceForSource(Object owner) {
        activeSequenceOwners.remove(owner);
        java.util.Iterator<Map.Entry<Object, Object>> steps = sequenceStepOwners.entrySet().iterator();
        while (steps.hasNext()) {
            Map.Entry<Object, Object> entry = steps.next();
            if (entry.getValue() != owner) continue;
            Object step = entry.getKey();
            steps.remove();
            Binding pressed = activeSequenceSources.get(step);
            if (pressed != null) releaseActiveSequenceBinding(pressed, step);
        }
    }

    private void cancelBindingSequences() {
        activeSequenceOwners.clear();
        sequenceStepOwners.clear();
        if (activeSequenceBindings.isEmpty()) {
            activeSequenceSources.clear();
            return;
        }

        boolean gamepadStateChanged = false;
        for (Map.Entry<Object, Binding> entry : activeSequenceSources.entrySet()) {
            if (entry.getValue() == Binding.GYRO_MODIFIER) {
                handleInputEvent(Binding.GYRO_MODIFIER, false, 0, entry.getKey());
            }
        }
        Binding[] bindings = activeSequenceBindings.keySet().toArray(new Binding[0]);
        for (int i = bindings.length - 1; i >= 0; i--) {
            Binding binding = bindings[i];
            if (binding != Binding.GYRO_MODIFIER) handleInputEvent(binding, false, 0, binding);
            gamepadStateChanged |= binding.isGamepad();
        }
        activeSequenceBindings.clear();
        activeSequenceSources.clear();
        if (gamepadStateChanged) commitGamepadState();
    }

    public void handleInputEvent(Binding binding, boolean isActionDown, float offset) {
        handleInputEvent(binding, isActionDown, offset, binding);
    }

    public void handleInputEvent(Binding binding, boolean isActionDown, float offset, Object source) {
        if (binding == null || binding == Binding.NONE) return;
        if (app.gamenative.actionbar.TargetNameplateClick.handle(binding, isActionDown)) return;
        if (app.gamenative.actionbar.NavigationAutoRun.handle(binding, isActionDown)) return;
        if (app.gamenative.combat.CombatAssistController.handle(binding, isActionDown)) return;
        if (isActionDown && app.gamenative.combat.CombatAssistController.isManualMovementBinding(binding)) {
            app.gamenative.combat.CombatAssistController.onManualMovementInput();
        }

        if (binding == Binding.GYRO_MODIFIER) {
            setGyroModifierPressed(source, isActionDown);
            return;
        }

        if (binding == Binding.OPEN_RADIAL_MENU) {
            if (radialMenuListener != null) radialMenuListener.onRadialMenuButtonStateChanged(isActionDown);
            return;
        }

        if (binding.isGamepad()) {
            if (profile == null) return;
            pendingTouchGamepadUpdate = true;
            WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
            GamepadState state = profile.getGamepadState();

            int buttonIdx = binding.ordinal() - Binding.GAMEPAD_BUTTON_A.ordinal();
            if (buttonIdx <= ExternalController.IDX_BUTTON_R2) {
                if (buttonIdx == ExternalController.IDX_BUTTON_L2) {
                    state.triggerL = isActionDown ? 1.0f : 0f;
                    state.setPressed(ExternalController.IDX_BUTTON_L2, isActionDown);
                } else if (buttonIdx == ExternalController.IDX_BUTTON_R2) {
                    state.triggerR = isActionDown ? 1.0f : 0f;
                    state.setPressed(ExternalController.IDX_BUTTON_R2, isActionDown);
                } else
                    state.setPressed(buttonIdx, isActionDown);
            }
            else if (binding == Binding.GAMEPAD_LEFT_THUMB_UP || binding == Binding.GAMEPAD_LEFT_THUMB_DOWN) {
                state.thumbLY = updateBaseStickAndGetMixedValue(binding, isActionDown, offset);
            }
            else if (binding == Binding.GAMEPAD_LEFT_THUMB_LEFT || binding == Binding.GAMEPAD_LEFT_THUMB_RIGHT) {
                state.thumbLX = updateBaseStickAndGetMixedValue(binding, isActionDown, offset);
            }
            else if (binding == Binding.GAMEPAD_RIGHT_THUMB_UP || binding == Binding.GAMEPAD_RIGHT_THUMB_DOWN) {
                state.thumbRY = updateBaseStickAndGetMixedValue(binding, isActionDown, offset);
            }
            else if (binding == Binding.GAMEPAD_RIGHT_THUMB_LEFT || binding == Binding.GAMEPAD_RIGHT_THUMB_RIGHT) {
                state.thumbRX = updateBaseStickAndGetMixedValue(binding, isActionDown, offset);
            }
            else if (binding == Binding.GAMEPAD_DPAD_UP || binding == Binding.GAMEPAD_DPAD_RIGHT ||
                     binding == Binding.GAMEPAD_DPAD_DOWN || binding == Binding.GAMEPAD_DPAD_LEFT) {
                state.dpad[binding.ordinal() - Binding.GAMEPAD_DPAD_UP.ordinal()] = isActionDown;
            }

            if (winHandler != null) {
                ExternalController controller = winHandler.getCurrentController();
                if (controller != null) controller.state.copy(state);
            }
        }
        else {
            if (binding == Binding.SHOW_KEYBOARD) {
                if (isActionDown) {
                    if (!showKeyboardPressed) {
                        showKeyboardPressed = true;
                        if (showKeyboardCallback != null) showKeyboardCallback.run();
                    }
                } else {
                    showKeyboardPressed = false;
                }
                return;
            }
            else if (binding == Binding.ALT_ENTER) {
                if (isActionDown) {
                    xServer.injectKeyPress(Binding.KEY_ALT_L.keycode);
                    xServer.injectKeyPress(Binding.KEY_ENTER.keycode);
                }
                else {
                    xServer.injectKeyRelease(Binding.KEY_ENTER.keycode);
                    xServer.injectKeyRelease(Binding.KEY_ALT_L.keycode);
                }
                return;
            }
            else if (binding == Binding.MOUSE_MOVE_LEFT || binding == Binding.MOUSE_MOVE_RIGHT) {
                mouseMoveOffset.x = isActionDown ? (offset != 0 ? offset : (binding == Binding.MOUSE_MOVE_LEFT ? -1 : 1)) : 0;
                if (isActionDown) createMouseMoveTimer();
            }
            else if (binding == Binding.MOUSE_MOVE_DOWN || binding == Binding.MOUSE_MOVE_UP) {
                mouseMoveOffset.y = isActionDown ? (offset != 0 ? offset : (binding == Binding.MOUSE_MOVE_UP ? -1 : 1)) : 0;
                if (isActionDown) createMouseMoveTimer();
            }
            else {
                Pointer.Button pointerButton = binding.getPointerButton();
                if (isActionDown) {
                    if (pointerButton != null) {
                        xServer.injectPointerButtonPress(pointerButton);
                    }
                    else binding.inject(xServer, true);
                }
                else {
                    if (pointerButton != null) {
                        xServer.injectPointerButtonRelease(pointerButton);
                    }
                    else binding.inject(xServer, false);
                }
            }
        }
    }

    /** Records a non-gyro stick contribution and returns it blended with the gyro value. */
    public synchronized float updateBaseStickAndGetMixedValue(Binding binding, boolean isActionDown, float offset) {
        float base;
        float gyro;
        switch (binding) {
            case GAMEPAD_LEFT_THUMB_UP:
            case GAMEPAD_LEFT_THUMB_DOWN:
                baseThumbLY = updateBaseAxis(baseThumbLY, binding == Binding.GAMEPAD_LEFT_THUMB_UP,
                        isActionDown, offset);
                base = baseThumbLY;
                gyro = gyroThumbLY;
                break;
            case GAMEPAD_LEFT_THUMB_LEFT:
            case GAMEPAD_LEFT_THUMB_RIGHT:
                baseThumbLX = updateBaseAxis(baseThumbLX, binding == Binding.GAMEPAD_LEFT_THUMB_LEFT,
                        isActionDown, offset);
                base = baseThumbLX;
                gyro = gyroThumbLX;
                break;
            case GAMEPAD_RIGHT_THUMB_UP:
            case GAMEPAD_RIGHT_THUMB_DOWN:
                baseThumbRY = updateBaseAxis(baseThumbRY, binding == Binding.GAMEPAD_RIGHT_THUMB_UP,
                        isActionDown, offset);
                base = baseThumbRY;
                gyro = gyroThumbRY;
                break;
            case GAMEPAD_RIGHT_THUMB_LEFT:
            case GAMEPAD_RIGHT_THUMB_RIGHT:
                baseThumbRX = updateBaseAxis(baseThumbRX, binding == Binding.GAMEPAD_RIGHT_THUMB_LEFT,
                        isActionDown, offset);
                base = baseThumbRX;
                gyro = gyroThumbRX;
                break;
            default:
                return 0f;
        }
        return isGyroStickTarget(binding)
                ? Mathf.clamp(base + gyro, -1f, 1f)
                : (isActionDown ? offset : 0f);
    }

    /** Records a physical stick contribution using the source axis' raw direction. */
    public synchronized float updatePhysicalStickAndGetMixedValue(
            Binding binding, boolean isActionDown, float offset, int sourceKeyCode) {
        float base;
        float gyro;
        switch (binding) {
            case GAMEPAD_LEFT_THUMB_UP:
            case GAMEPAD_LEFT_THUMB_DOWN:
                baseThumbLY = updatePhysicalBaseAxis(baseThumbLY, isActionDown, offset, sourceKeyCode);
                base = baseThumbLY;
                gyro = gyroThumbLY;
                break;
            case GAMEPAD_LEFT_THUMB_LEFT:
            case GAMEPAD_LEFT_THUMB_RIGHT:
                baseThumbLX = updatePhysicalBaseAxis(baseThumbLX, isActionDown, offset, sourceKeyCode);
                base = baseThumbLX;
                gyro = gyroThumbLX;
                break;
            case GAMEPAD_RIGHT_THUMB_UP:
            case GAMEPAD_RIGHT_THUMB_DOWN:
                baseThumbRY = updatePhysicalBaseAxis(baseThumbRY, isActionDown, offset, sourceKeyCode);
                base = baseThumbRY;
                gyro = gyroThumbRY;
                break;
            case GAMEPAD_RIGHT_THUMB_LEFT:
            case GAMEPAD_RIGHT_THUMB_RIGHT:
                baseThumbRX = updatePhysicalBaseAxis(baseThumbRX, isActionDown, offset, sourceKeyCode);
                base = baseThumbRX;
                gyro = gyroThumbRX;
                break;
            default:
                return 0f;
        }
        return isGyroStickTarget(binding)
                ? Mathf.clamp(base + gyro, -1f, 1f)
                : (isActionDown ? offset : 0f);
    }

    private static float updateBaseAxis(float current, boolean negativeDirection, boolean isActionDown, float offset) {
        if (isActionDown) return offset;
        if (current == 0f) return 0f;
        boolean currentIsNegative = current < 0f;
        return currentIsNegative == negativeDirection ? 0f : current;
    }

    public static float updatePhysicalBaseAxis(float current, boolean isActionDown, float offset, int sourceKeyCode) {
        if (isActionDown) return offset;
        if (current == 0f) return 0f;
        int sourceDirection = getPhysicalSourceDirection(sourceKeyCode);
        if (sourceDirection == 0) return 0f;
        return (current < 0f) == (sourceDirection < 0) ? 0f : current;
    }

    private static int getPhysicalSourceDirection(int sourceKeyCode) {
        switch (sourceKeyCode) {
            case ExternalControllerBinding.AXIS_X_NEGATIVE:
            case ExternalControllerBinding.AXIS_Y_POSITIVE:
            case ExternalControllerBinding.AXIS_Z_NEGATIVE:
            case ExternalControllerBinding.AXIS_RZ_POSITIVE:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_DPAD_UP:
                return -1;
            case ExternalControllerBinding.AXIS_X_POSITIVE:
            case ExternalControllerBinding.AXIS_Y_NEGATIVE:
            case ExternalControllerBinding.AXIS_Z_POSITIVE:
            case ExternalControllerBinding.AXIS_RZ_NEGATIVE:
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return 1;
            default:
                return 0;
        }
    }

    private boolean isGyroStickTarget(Binding binding) {
        if (gyroMode == GyroSettings.MODE_LEFT_STICK) {
            return binding == Binding.GAMEPAD_LEFT_THUMB_UP
                    || binding == Binding.GAMEPAD_LEFT_THUMB_RIGHT
                    || binding == Binding.GAMEPAD_LEFT_THUMB_DOWN
                    || binding == Binding.GAMEPAD_LEFT_THUMB_LEFT;
        }
        if (gyroMode == GyroSettings.MODE_RIGHT_STICK) {
            return binding == Binding.GAMEPAD_RIGHT_THUMB_UP
                    || binding == Binding.GAMEPAD_RIGHT_THUMB_RIGHT
                    || binding == Binding.GAMEPAD_RIGHT_THUMB_DOWN
                    || binding == Binding.GAMEPAD_RIGHT_THUMB_LEFT;
        }
        return false;
    }

    private void updateGyroMouse(int x, int y) {
        if (xServer == null || (x == 0 && y == 0)) return;
        if (xServer.isRelativeMouseMovement()) {
            xServer.getWinHandler().mouseEvent(MouseEventFlags.MOVE, x, y, 0);
        }
        else {
            xServer.injectPointerMoveDelta(x, y);
        }
    }

    private synchronized void updateGyroStick(boolean rightStick, float x, float y) {
        if (gyroProfile == null) return;
        GamepadState state = gyroProfile.getGamepadState();
        final float mixedX;
        final float mixedY;
        if (rightStick) {
            gyroThumbRX = x;
            gyroThumbRY = y;
            mixedX = Mathf.clamp(baseThumbRX + gyroThumbRX, -1f, 1f);
            mixedY = Mathf.clamp(baseThumbRY + gyroThumbRY, -1f, 1f);
        }
        else {
            gyroThumbLX = x;
            gyroThumbLY = y;
            mixedX = Mathf.clamp(baseThumbLX + gyroThumbLX, -1f, 1f);
            mixedY = Mathf.clamp(baseThumbLY + gyroThumbLY, -1f, 1f);
        }
        if (!state.updateThumbstick(rightStick, mixedX, mixedY)) return;

        WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        if (winHandler != null) {
            ExternalController controller = winHandler.getCurrentController();
            if (controller != null) controller.state.copyThumbstick(state, rightStick);
            winHandler.sendGamepadState();
            winHandler.sendVirtualGamepadState(state);
        }
    }

    private synchronized void resetThumbContributions() {
        ControlsProfile outgoingProfile = gyroProfile;
        baseThumbLX = 0f;
        baseThumbLY = 0f;
        baseThumbRX = 0f;
        baseThumbRY = 0f;
        gyroThumbLX = 0f;
        gyroThumbLY = 0f;
        gyroThumbRX = 0f;
        gyroThumbRY = 0f;

        if (outgoingProfile == null) return;
        GamepadState state = outgoingProfile.getGamepadState();
        state.thumbLX = 0f;
        state.thumbLY = 0f;
        state.thumbRX = 0f;
        state.thumbRY = 0f;

        WinHandler winHandler = xServer != null ? xServer.getWinHandler() : null;
        if (winHandler != null) {
            winHandler.sendGamepadState();
            winHandler.sendVirtualGamepadState(state);
        }
    }

    public Bitmap getIcon(byte id) {
        if (icons[id] == null) {
            Context context = getContext();
            try (InputStream is = context.getAssets().open("inputcontrols/icons/"+id+".png")) {
                icons[id] = BitmapFactory.decodeStream(is);
            }
            catch (IOException e) {}
        }
        return icons[id];
    }
}
