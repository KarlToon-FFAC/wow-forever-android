package com.winlator.widget;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;

import app.gamenative.haptics.ClickHapticSettings;
import app.gamenative.haptics.ClickHapticStrength;
import com.winlator.inputcontrols.ControlElement;

/**
 * Keyboard-style "micro tick" for tapping on-screen controls (optional, see {@link ClickHapticSettings}).
 *
 * <p>The best feel on a modern linear motor is a hardware primitive: {@code PRIMITIVE_TICK}/{@code PRIMITIVE_CLICK}
 * (API 30+) are ~5-15 ms, crisp, and amplitude-scalable, which is what the stock keyboards approximate with
 * {@code KEYBOARD_TAP}. Devices without them degrade in order to predefined {@code EFFECT_TICK/CLICK/HEAVY_CLICK}
 * (API 29), a very short amplitude-controlled one-shot, and finally {@code performHapticFeedback(KEYBOARD_TAP)}
 * so an OEM-tuned or ERM motor still gets a sane pulse instead of a long buzz.
 *
 * <p>The touch path is allocation-free: effects are built once per strength, a minimum interval keeps rapid taps
 * from smearing into one buzz on the motor, and every failure is swallowed (the haptic is never worth a crash).
 * Only discrete taps and item changes call in here; stick drags and repeating output never do.
 */
final class ControlClickHaptics {
    enum Kind { PRESS, SELECT }

    enum Mode { NONE, PRIMITIVE, PREDEFINED, ONE_SHOT, VIEW }

    /** What to play for one (kind, strength) on one device. Immutable and cheap to compare in tests. */
    static final class Plan {
        final Mode mode;
        final int primitive;
        final float scale;
        final int predefined;
        final long durationMs;
        final int amplitude;

        Plan(Mode mode, int primitive, float scale, int predefined, long durationMs, int amplitude) {
            this.mode = mode;
            this.primitive = primitive;
            this.scale = scale;
            this.predefined = predefined;
            this.durationMs = durationMs;
            this.amplitude = amplitude;
        }

        static final Plan NONE = new Plan(Mode.NONE, 0, 0f, 0, 0, 0);
    }

    /** What the device's vibrator can do, probed once. */
    static final class Capabilities {
        final int sdk;
        final boolean hasVibrator, primitiveTick, primitiveClick, effectTick, effectClick, effectHeavyClick, amplitudeControl;

        Capabilities(int sdk, boolean hasVibrator, boolean primitiveTick, boolean primitiveClick, boolean effectTick,
                     boolean effectClick, boolean effectHeavyClick, boolean amplitudeControl) {
            this.sdk = sdk;
            this.hasVibrator = hasVibrator;
            this.primitiveTick = primitiveTick;
            this.primitiveClick = primitiveClick;
            this.effectTick = effectTick;
            this.effectClick = effectClick;
            this.effectHeavyClick = effectHeavyClick;
            this.amplitudeControl = amplitudeControl;
        }
    }

    // Compile-time constants, inlined: no class-loading of API 29/30 types on older devices.
    static final int PRIMITIVE_CLICK = VibrationEffect.Composition.PRIMITIVE_CLICK;
    static final int PRIMITIVE_TICK = VibrationEffect.Composition.PRIMITIVE_TICK;
    static final int EFFECT_TICK = VibrationEffect.EFFECT_TICK;
    static final int EFFECT_CLICK = VibrationEffect.EFFECT_CLICK;
    static final int EFFECT_HEAVY_CLICK = VibrationEffect.EFFECT_HEAVY_CLICK;

    static final long PRESS_MIN_GAP_MS = 25;
    static final long SELECT_MIN_GAP_MS = 45;
    private static final long SYSTEM_RECHECK_MS = 2000;

    private static final float[] PRESS_TICK_SCALE = {.55f, .85f, 1f};
    private static final float[] PRESS_CLICK_SCALE = {.35f, .5f, 1f};
    private static final float[] SELECT_TICK_SCALE = {.3f, .45f, .65f};
    private static final float[] SELECT_CLICK_SCALE = {.2f, .3f, .45f};
    private static final long[] PRESS_ONE_SHOT_MS = {8, 12, 16};
    private static final int[] PRESS_ONE_SHOT_AMP = {80, 140, 220};
    private static final long[] SELECT_ONE_SHOT_MS = {6, 8, 10};
    private static final int[] SELECT_ONE_SHOT_AMP = {50, 80, 120};

    /** Picks the best available mechanism. Pure function of the device capabilities. */
    static Plan plan(Capabilities caps, Kind kind, ClickHapticStrength strength) {
        int s = strength.ordinal();
        boolean press = kind == Kind.PRESS;
        if (caps.hasVibrator) {
            if (caps.sdk >= 30 && (caps.primitiveTick || caps.primitiveClick)) {
                // A press is a crisp "click" at medium/strong where the motor has one; a selection is always a faint tick.
                boolean useClick = caps.primitiveClick && (!caps.primitiveTick || (press && s >= 1));
                if (useClick) {
                    return new Plan(Mode.PRIMITIVE, PRIMITIVE_CLICK, (press ? PRESS_CLICK_SCALE : SELECT_CLICK_SCALE)[s], 0, 0, 0);
                }
                return new Plan(Mode.PRIMITIVE, PRIMITIVE_TICK, (press ? PRESS_TICK_SCALE : SELECT_TICK_SCALE)[s], 0, 0, 0);
            }
            if (caps.sdk >= 29) {
                int effect = press ? (s == 0 ? EFFECT_TICK : s == 1 ? EFFECT_CLICK : EFFECT_HEAVY_CLICK) : EFFECT_TICK;
                boolean ok = effect == EFFECT_TICK ? caps.effectTick : effect == EFFECT_CLICK ? caps.effectClick : caps.effectHeavyClick;
                if (ok) return new Plan(Mode.PREDEFINED, 0, 0f, effect, 0, 0);
            }
            if (caps.amplitudeControl) {
                return new Plan(Mode.ONE_SHOT, 0, 0f, 0, (press ? PRESS_ONE_SHOT_MS : SELECT_ONE_SHOT_MS)[s],
                        (press ? PRESS_ONE_SHOT_AMP : SELECT_ONE_SHOT_AMP)[s]);
            }
        }
        // No usable vibrator API: let the system's own keyboard-tap haptic decide (no-op if it has none).
        return new Plan(Mode.VIEW, 0, 0f, 0, 0, 0);
    }

    /** Minimum gap between pulses; taps closer together than this are dropped so the motor never smears. */
    static boolean gateAllows(long now, long last, Kind kind) {
        if (last < 0 || now < last) return true; // never fired yet, or the clock went backwards
        return now - last >= (kind == Kind.PRESS ? PRESS_MIN_GAP_MS : SELECT_MIN_GAP_MS);
    }

    /** True for controls where touching them is a discrete click. Sticks, trackpads and sliders stay silent. */
    static boolean clicks(ControlElement.Type type) {
        switch (type) {
            case BUTTON: case D_PAD: case SHOOTER_MODE: case MODE_SHIFT: return true;
            default: return false;
        }
    }

    private final View view;
    private final Plan[][] plans = new Plan[2][3];
    private final VibrationEffect[][] effects = new VibrationEffect[2][3];
    private boolean probed;
    private Vibrator vibrator;
    private Capabilities capabilities;
    private boolean vibratorFailed;
    private boolean systemAllows = true;
    private boolean systemChecked;
    private long systemCheckedAt;
    private long lastFired = -1;
    private VibrationAttributes touchAttributes;

    ControlClickHaptics(View view) { this.view = view; }

    boolean isEnabled() { return ClickHapticSettings.isEnabled(view.getContext()); }

    void press() { fire(Kind.PRESS); }

    void select() { fire(Kind.SELECT); }

    private void fire(Kind kind) {
        try {
            Context context = view.getContext();
            if (!ClickHapticSettings.isEnabled(context)) return;
            long now = android.os.SystemClock.uptimeMillis();
            if (!gateAllows(now, lastFired, kind)) return;
            if (!systemAllows(context, now)) return;
            ensureProbed(context);
            ClickHapticStrength strength = ClickHapticSettings.strength(context);
            Plan plan = planFor(kind, strength);
            lastFired = now;
            play(plan, kind, strength);
        } catch (RuntimeException e) {
            // A haptic must never break touch input; fall back to the view pulse next time.
            vibratorFailed = true;
            plansReset();
        }
    }

    private boolean systemAllows(Context context, long now) {
        if (!systemChecked || now - systemCheckedAt >= SYSTEM_RECHECK_MS || now < systemCheckedAt) {
            systemChecked = true;
            systemCheckedAt = now;
            // Honour the system "touch feedback" switch: with it off the user asked for no tap haptics at all.
            systemAllows = view.isHapticFeedbackEnabled() && Settings.System.getInt(context.getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0;
        }
        return systemAllows;
    }

    private void ensureProbed(Context context) {
        if (probed) return;
        probed = true;
        int sdk = Build.VERSION.SDK_INT;
        boolean permitted = context.checkSelfPermission(Manifest.permission.VIBRATE) == PackageManager.PERMISSION_GRANTED;
        vibrator = permitted ? (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE) : null;
        boolean has = vibrator != null && vibrator.hasVibrator();
        boolean pTick = false, pClick = false, eTick = false, eClick = false, eHeavy = false;
        if (has && sdk >= 30) {
            pTick = vibrator.areAllPrimitivesSupported(PRIMITIVE_TICK);
            pClick = vibrator.areAllPrimitivesSupported(PRIMITIVE_CLICK);
            eTick = vibrator.areAllEffectsSupported(EFFECT_TICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES;
            eClick = vibrator.areAllEffectsSupported(EFFECT_CLICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES;
            eHeavy = vibrator.areAllEffectsSupported(EFFECT_HEAVY_CLICK) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES;
        } else if (has && sdk == 29) {
            // API 29 cannot ask; the system falls back to its own pattern for an unsupported predefined effect.
            eTick = eClick = eHeavy = true;
        }
        capabilities = new Capabilities(sdk, has, pTick, pClick, eTick, eClick, eHeavy, has && vibrator.hasAmplitudeControl());
    }

    private Plan planFor(Kind kind, ClickHapticStrength strength) {
        int k = kind.ordinal(), s = strength.ordinal();
        if (vibratorFailed) return plans[k][s] = new Plan(Mode.VIEW, 0, 0f, 0, 0, 0);
        Plan plan = plans[k][s];
        if (plan == null) {
            plan = plans[k][s] = plan(capabilities, kind, strength);
            effects[k][s] = buildEffect(plan);
        }
        return plan;
    }

    private void plansReset() {
        for (int k = 0; k < 2; k++) for (int s = 0; s < 3; s++) { plans[k][s] = null; effects[k][s] = null; }
    }

    private static VibrationEffect buildEffect(Plan plan) {
        switch (plan.mode) {
            case PRIMITIVE:
                return VibrationEffect.startComposition().addPrimitive(plan.primitive, plan.scale).compose();
            case PREDEFINED:
                return VibrationEffect.createPredefined(plan.predefined);
            case ONE_SHOT:
                return VibrationEffect.createOneShot(plan.durationMs, plan.amplitude);
            default:
                return null;
        }
    }

    private void play(Plan plan, Kind kind, ClickHapticStrength strength) {
        VibrationEffect effect = effects[kind.ordinal()][strength.ordinal()];
        switch (plan.mode) {
            case PRIMITIVE: case PREDEFINED: case ONE_SHOT:
                if (effect == null || vibrator == null) return;
                if (Build.VERSION.SDK_INT >= 33) {
                    if (touchAttributes == null) touchAttributes = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH);
                    vibrator.vibrate(effect, touchAttributes);
                }
                else vibrator.vibrate(effect);
                break;
            case VIEW:
                view.performHapticFeedback(kind == Kind.SELECT ? HapticFeedbackConstants.CLOCK_TICK : HapticFeedbackConstants.KEYBOARD_TAP);
                break;
            default:
                break;
        }
    }
}
