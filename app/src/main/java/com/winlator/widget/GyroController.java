package com.winlator.widget;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import android.view.WindowManager;

import androidx.annotation.NonNull;

import app.gamenative.data.GyroSettings;
import com.winlator.inputcontrols.GamepadState;

import java.util.HashSet;
import java.util.Set;

/** Converts the device gyroscope into timestamp-independent mouse or stick output. */
class GyroController implements SensorEventListener {
    interface CalibrationListener {
        void onGyroCalibrated(@NonNull GyroCalibrator.Result result);
    }

    interface Listener {
        void onGyroMouseDelta(int x, int y);
        void onGyroStick(float x, float y, boolean rightStick);
        void onGyroActiveChanged(boolean active);
    }

    static final int SENSOR_PERIOD_US = 5_000;
    static final long MIN_STICK_OUTPUT_INTERVAL_NS = 10_000_000L;
    static final float MOUSE_PIXELS_PER_RADIAN = 450f;
    static final float STICK_UNITS_PER_RADIAN_PER_SECOND = 0.35f;
    private static final float MAX_MOUSE_EVENT_DELTA_SECONDS = 0.25f;
    private static final float MAX_SMOOTHING_DELTA_SECONDS = 0.05f;
    private static final float RADIANS_TO_DEGREES = (float)(180.0 / Math.PI);
    /** Gravity must lean at least ~11.5° off the measuring axis for a well-conditioned angle. */
    static final float MIN_TILT_PROJECTION = 0.2f;
    /** Per-sample low-pass weight when tilt has to come from the raw accelerometer. */
    static final float ACCELEROMETER_UP_FILTER = 0.1f;
    static final long CALIBRATION_SETTLE_MS = 250L;
    static final long CALIBRATION_WINDOW_MS = 600L;

    private final SensorManager sensorManager;
    private final Sensor gyroscopeSensor;
    private final Sensor orientationSensor;
    private final Listener listener;
    private final WindowManager windowManager;
    private final float[] calibratedNeutralUp = new float[3];
    private final float[] deviceUp = new float[3];
    private final float[] displayUp = new float[3];
    private final float[] displayNeutralUp = new float[3];
    private final UpExtractor upExtractor = new UpExtractor();
    private SensorEventListener calibrationListener;
    private Handler calibrationHandler;
    private final Set<Object> modifierSources = new HashSet<>();
    private final Object defaultModifierSource = new Object();

    private volatile GyroSettings settings = new GyroSettings();
    private boolean editMode;
    private boolean hasProfile;
    private boolean attached;
    private boolean foreground = true;
    private boolean gameplayActive = true;
    private boolean overlaySuppressed;
    private boolean modifierPressed;
    private boolean toggleActive;
    private boolean registered;
    private boolean reportedActive;
    private volatile Sensor registeredSensor;
    private long lastTimestampNs;
    private long lastSmoothingTimestampNs;
    private double mouseRemainderX;
    private double mouseRemainderY;
    private boolean hasSmoothedRates;
    private float smoothedRateX;
    private float smoothedRateY;
    private boolean hasDispatchedStick;
    private short lastDispatchedStickX;
    private short lastDispatchedStickY;
    private boolean lastDispatchedRightStick;
    private long lastStickOutputTimestampNs;

    GyroController(@NonNull Context context, @NonNull Listener listener) {
        this.listener = listener;
        sensorManager = (SensorManager)context.getSystemService(Context.SENSOR_SERVICE);
        gyroscopeSensor = sensorManager != null
                ? sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
                : null;
        Sensor gameRotationSensor = sensorManager != null
                ? sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
                : null;
        // Tilt only needs the gravity direction, so any of these sources works; the fused rotation
        // vectors are smoothest, the raw accelerometer is filtered.
        Sensor tilt = gameRotationSensor;
        if (tilt == null && sensorManager != null) tilt = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR);
        if (tilt == null && sensorManager != null) tilt = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY);
        if (tilt == null && sensorManager != null) tilt = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        orientationSensor = tilt;
        windowManager = (WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
    }

    boolean isAvailable() {
        return gyroscopeSensor != null;
    }

    boolean isTiltAvailable() {
        return orientationSensor != null;
    }

    synchronized void setSettings(@NonNull GyroSettings value) {
        GyroSettings normalized = value.normalized();
        boolean settingsChanged = !settings.equals(normalized);
        boolean targetChanged = settings.getMode() != normalized.getMode();
        boolean activationChanged = settings.getActivationMode() != normalized.getActivationMode();
        boolean motionStyleChanged = settings.getTiltSteeringEnabled() != normalized.getTiltSteeringEnabled();
        if (settingsChanged) clearOutput();
        if (targetChanged || activationChanged || motionStyleChanged) {
            unregister();
        }
        settings = normalized;
        if (activationChanged || normalized.getMode() == GyroSettings.MODE_DISABLED) {
            clearModifierSources();
            toggleActive = false;
        }
        if (settingsChanged) resetMotionState();
        updateRegistration();
    }

    synchronized void setEditMode(boolean value) {
        if (editMode != value) {
            clearOutput();
            if (value) clearModifierSources();
        }
        editMode = value;
        updateRegistration();
    }

    synchronized void setHasProfile(boolean value) {
        if (hasProfile && !value) {
            clearOutput();
            clearModifierSources();
        }
        hasProfile = value;
        updateRegistration();
    }

    synchronized void setForeground(boolean value) {
        if (foreground && !value) {
            clearOutput();
            clearModifierSources();
        }
        foreground = value;
        updateRegistration();
    }

    synchronized void setGameplayActive(boolean value) {
        if (gameplayActive && !value) {
            clearOutput();
            clearModifierSources();
        }
        gameplayActive = value;
        updateRegistration();
    }

    synchronized void setOverlaySuppressed(boolean value) {
        if (!overlaySuppressed && value) {
            clearOutput();
            clearModifierSources();
        }
        overlaySuppressed = value;
        updateRegistration();
    }

    synchronized void setModifierPressed(boolean value) {
        setModifierPressed(defaultModifierSource, value);
    }

    synchronized void setModifierPressed(@NonNull Object source, boolean value) {
        boolean wasActive = isActivationSatisfied();
        boolean wasPressed = modifierPressed;
        boolean changed = value ? modifierSources.add(source) : modifierSources.remove(source);
        if (!changed) return;
        modifierPressed = !modifierSources.isEmpty();
        if (settings.getActivationMode() == GyroSettings.ACTIVATION_TOGGLE && modifierPressed && !wasPressed) {
            toggleActive = !toggleActive;
        }
        if (wasActive && !isActivationSatisfied()) clearOutput();
        updateRegistration();
    }

    synchronized void clearModifierSources() {
        modifierSources.clear();
        modifierPressed = false;
    }

    synchronized void resetActivationState() {
        boolean wasActive = isActivationSatisfied();
        clearModifierSources();
        toggleActive = false;
        if (registered && wasActive && !isActivationSatisfied()) clearOutput();
        updateRegistration();
    }

    synchronized void onAttachedToWindow() {
        attached = true;
        updateRegistration();
    }

    synchronized void onDetachedFromWindow() {
        attached = false;
        cancelCalibration();
        clearModifierSources();
        unregister();
        clearOutput();
    }

    @Override
    public synchronized void onSensorChanged(SensorEvent event) {
        Sensor activeSensor = registeredSensor;
        if (event == null || event.sensor == null || activeSensor == null
                || event.sensor.getType() != activeSensor.getType() || event.values == null) return;
        if (!shouldRun()) return;

        int rotation = Surface.ROTATION_0;
        if (windowManager != null && windowManager.getDefaultDisplay() != null) {
            rotation = windowManager.getDefaultDisplay().getRotation();
        }

        if (isTiltSteeringActive()) {
            processTiltSteering(event, rotation);
            return;
        }

        if (event.sensor.getType() != Sensor.TYPE_GYROSCOPE || event.values.length < 2
                || !Float.isFinite(event.values[0]) || !Float.isFinite(event.values[1])) return;
        float[] rates = mapAndFilterRates(
                -(event.values[1] - settings.getGyroBiasY()),
                -(event.values[0] - settings.getGyroBiasX()),
                rotation);
        if (settings.getMode() == GyroSettings.MODE_MOUSE) {
            if (settings.getSmoothingMilliseconds() > 0f) {
                rates = smoothRates(rates[0], rates[1], event.timestamp);
            }
            if (lastTimestampNs == 0L) {
                lastTimestampNs = event.timestamp;
                return;
            }
            float seconds = (event.timestamp - lastTimestampNs) * 1.0e-9f;
            lastTimestampNs = event.timestamp;
            if (!(seconds > 0f) || seconds > MAX_MOUSE_EVENT_DELTA_SECONDS) return;

            int[] delta = integrateMouse(rates[0], rates[1], seconds);
            int deltaX = delta[0];
            int deltaY = delta[1];
            if (deltaX != 0 || deltaY != 0) listener.onGyroMouseDelta(deltaX, deltaY);
            return;
        }

        float x = rates[0] * STICK_UNITS_PER_RADIAN_PER_SECOND * settings.getSensitivity();
        float y = rates[1] * STICK_UNITS_PER_RADIAN_PER_SECOND
                * settings.getSensitivity() * settings.getVerticalScale();
        float[] stick = applyStickResponse(x, y, event.timestamp);
        dispatchStickOutput(
                stick[0],
                stick[1],
                settings.getMode() == GyroSettings.MODE_RIGHT_STICK,
                event.timestamp);
    }

    private void processTiltSteering(SensorEvent event, int rotation) {
        final boolean screenRoll = settings.getScreenRollSteering() && settings.getMode() == GyroSettings.MODE_RIGHT_STICK;
        int type = event.sensor.getType();
        if (!upExtractor.extract(type, event.values, deviceUp)) return;
        toDisplayFrame(deviceUp, rotation, displayUp);
        float steeringAngle;
        if (settings.getNeutralCalibrated()) {
            // The user chose a custom zero pose: measure relative to it.
            calibratedNeutralUp[0] = settings.getNeutralUpX();
            calibratedNeutralUp[1] = settings.getNeutralUpY();
            calibratedNeutralUp[2] = settings.getNeutralUpZ();
            toDisplayFrame(calibratedNeutralUp, rotation, displayNeutralUp);
            steeringAngle = tiltRadians(displayNeutralUp, displayUp, screenRoll);
        } else {
            // Default zero: the phone vertical to the ground, never the pose gyro was enabled in.
            steeringAngle = verticalTiltRadians(displayUp, screenRoll);
        }
        if (!Float.isFinite(steeringAngle)) return;

        float x = tiltAngleToStick(
                steeringAngle,
                0f,
                settings.getTiltFullScaleDegrees(),
                settings.getTiltDeadzoneDegrees(),
                settings.getInvertX());
        if (screenRoll && x == 0f) {
            hasSmoothedRates = false;
            dispatchStickOutput(0f, 0f, true, event.timestamp);
            return;
        }
        float[] stick = applyStickResponse(x, 0f, event.timestamp);
        dispatchStickOutput(
                stick[0],
                0f,
                settings.getMode() == GyroSettings.MODE_RIGHT_STICK,
                event.timestamp);
    }

    void dispatchStickOutput(float x, float y, boolean rightStick, long timestampNs) {
        short encodedX = GamepadState.encodeThumbAxis(x);
        short encodedY = GamepadState.encodeThumbAxis(y);
        if (hasDispatchedStick
                && rightStick == lastDispatchedRightStick
                && encodedX == lastDispatchedStickX
                && encodedY == lastDispatchedStickY) return;

        boolean neutral = encodedX == 0 && encodedY == 0;
        if (hasDispatchedStick
                && !neutral
                && timestampNs > lastStickOutputTimestampNs
                && timestampNs - lastStickOutputTimestampNs < MIN_STICK_OUTPUT_INTERVAL_NS) return;

        hasDispatchedStick = true;
        lastDispatchedStickX = encodedX;
        lastDispatchedStickY = encodedY;
        lastDispatchedRightStick = rightStick;
        lastStickOutputTimestampNs = timestampNs;
        listener.onGyroStick(x, y, rightStick);
    }

    /** Twist around the neutral screen normal. Quaternion order is Android's [w, x, y, z]. */
    static float screenRollRadians(float[] center, float[] current) {
        // Scalar and Z components of conjugate(center) * current. Clockwise input turns right.
        float w = center[0] * current[0] + center[1] * current[1]
                + center[2] * current[2] + center[3] * current[3];
        float z = center[0] * current[3] - center[1] * current[2]
                + center[2] * current[1] - center[3] * current[0];
        if (w * w + z * z < 1e-8f) return 0f;
        return (float)Math.IEEEremainder(-2.0 * Math.atan2(z, w), 2.0 * Math.PI);
    }

    static boolean isRotationVector(int type) {
        return type == Sensor.TYPE_GAME_ROTATION_VECTOR || type == Sensor.TYPE_ROTATION_VECTOR;
    }

    /**
     * World "up" expressed in device coordinates: the third row of the rotation matrix for rotation
     * vectors, or the normalized gravity/accelerometer reading (which points up at rest).
     */
    static boolean deviceUpFromRotationVector(float[] rv, float[] out) {
        if (rv == null || rv.length < 3) return false;
        for (int i = 0; i < Math.min(4, rv.length); i++) {
            if (!Float.isFinite(rv[i])) return false;
        }
        float x = rv[0], y = rv[1], z = rv[2];
        float w = rv.length >= 4 ? rv[3] : (float)Math.sqrt(Math.max(0.0, 1.0 - x * x - y * y - z * z));
        out[0] = 2f * (x * z - y * w);
        out[1] = 2f * (y * z + x * w);
        out[2] = 1f - 2f * x * x - 2f * y * y;
        return normalize(out);
    }

    static boolean normalize(float[] v) {
        float length = (float)Math.sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]);
        if (!(length > 1e-6f) || !Float.isFinite(length)) return false;
        v[0] /= length;
        v[1] /= length;
        v[2] /= length;
        return true;
    }

    /** Same axes as remapCoordinateSystem for the display rotation: X right, Y up, Z out of the screen. */
    static void toDisplayFrame(float[] device, int displayRotation, float[] out) {
        float x = device[0], y = device[1], z = device[2];
        switch (displayRotation) {
            case Surface.ROTATION_90: out[0] = y; out[1] = -x; break;
            case Surface.ROTATION_180: out[0] = -x; out[1] = -y; break;
            case Surface.ROTATION_270: out[0] = -y; out[1] = x; break;
            default: out[0] = x; out[1] = y; break;
        }
        out[2] = z;
    }

    /**
     * Default (uncalibrated) steering angle against true vertical-to-ground. {@code up} is the unit
     * world-up vector in display coordinates (x right, y up the screen, z out of the screen), so it
     * already follows the current display rotation: "vertical" always means gravity lying in the
     * screen's own vertical plane (ux == 0) in whatever orientation the UI is drawn.
     *
     * <ul>
     *   <li>Tilt left/right (rotation about the screen's vertical axis, phone flat-ish or pitched):
     *       {@code asin(-ux)}, the angle between gravity and the vertical plane. Pitching the phone
     *       toward or away from you leaves ux at 0, so it never steers, and equal left/right tilts
     *       are exact mirror images.</li>
     *   <li>Screen roll (steering wheel, rotation about the screen normal): the twist
     *       {@code atan2(-ux, uy)}, which is the full wheel angle however far the phone is pitched.
     *       With the phone nearly flat the wheel angle is undefined, so it reads 0.</li>
     * </ul>
     *
     * @return radians, positive = right.
     */
    static float verticalTiltRadians(float[] up, boolean screenRoll) {
        if (screenRoll) {
            if (up[1] < MIN_TILT_PROJECTION) return 0f;
            return (float)Math.atan2(-up[0], up[1]);
        }
        return (float)Math.asin(Math.max(-1f, Math.min(1f, -up[0])));
    }

    /**
     * Signed steering angle from the neutral pose, using only gravity so turning your body (yaw)
     * never steers. Both vectors are display-frame "up".
     *
     * <p>The frame is first turned about the screen normal so the neutral pose has no sideways lean.
     * A crooked grip then becomes the true center, which makes equal left and right tilts produce
     * mirror-image angles; the old Euler roll minus a captured center did not.
     *
     * @param screenRoll true for a twist about the screen normal (steering wheel), false for the
     *                   classic roll about the screen's vertical axis.
     * @return radians, positive = right, or NaN when gravity is too close to the measuring axis.
     */
    static float tiltRadians(float[] neutralUp, float[] up, boolean screenRoll) {
        float nx = neutralUp[0], ny = neutralUp[1], nz = neutralUp[2];
        float neutralPlanar = (float)Math.hypot(nx, ny);
        if (screenRoll) {
            float planar = (float)Math.hypot(up[0], up[1]);
            if (neutralPlanar < MIN_TILT_PROJECTION || planar < MIN_TILT_PROJECTION) return Float.NaN;
            // Gravity seen from the device turns counter-clockwise when the phone turns clockwise.
            return (float)Math.atan2(nx * up[1] - ny * up[0], nx * up[0] + ny * up[1]);
        }
        float c = 1f, s = 0f;
        if (neutralPlanar >= MIN_TILT_PROJECTION) {
            c = ny / neutralPlanar;
            s = nx / neutralPlanar;
        }
        float ux = up[0] * c - up[1] * s;
        float uz = up[2];
        float neutralX = nx * c - ny * s;
        if ((float)Math.hypot(neutralX, nz) < MIN_TILT_PROJECTION
                || (float)Math.hypot(ux, uz) < MIN_TILT_PROJECTION) return Float.NaN;
        // Same convention as getOrientation roll (atan2(-x, z)), measured relative to the neutral.
        return (float)Math.atan2(neutralX * uz - nz * ux, neutralX * ux + nz * uz);
    }

    /** Captures the current pose and gyroscope drift while the phone is held still. */
    synchronized boolean startCalibration(@NonNull CalibrationListener callback) {
        cancelCalibration();
        if (sensorManager == null || (orientationSensor == null && gyroscopeSensor == null)) {
            callback.onGyroCalibrated(new GyroCalibrator.Result(GyroCalibrator.Status.NO_DATA, null, null));
            return false;
        }
        final GyroCalibrator calibrator = new GyroCalibrator();
        final UpExtractor extractor = new UpExtractor();
        final float[] up = new float[3];
        final boolean[] collecting = {false};
        final SensorEventListener sensorListener = new SensorEventListener() {
            @Override
            public void onSensorChanged(SensorEvent event) {
                if (event == null || event.sensor == null || event.values == null) return;
                synchronized (GyroController.this) {
                    if (calibrationListener != this) return;
                    int type = event.sensor.getType();
                    if (type == Sensor.TYPE_GYROSCOPE) {
                        if (collecting[0] && event.values.length >= 3) {
                            calibrator.addRate(event.values[0], event.values[1], event.values[2]);
                        }
                    } else if (extractor.extract(type, event.values, up) && collecting[0]) {
                        calibrator.addUp(up[0], up[1], up[2]);
                    }
                }
            }

            @Override
            public void onAccuracyChanged(Sensor sensor, int accuracy) {}
        };
        calibrationListener = sensorListener;
        boolean any = false;
        if (orientationSensor != null) any |= sensorManager.registerListener(sensorListener, orientationSensor, SENSOR_PERIOD_US);
        if (gyroscopeSensor != null) any |= sensorManager.registerListener(sensorListener, gyroscopeSensor, SENSOR_PERIOD_US);
        if (!any) {
            cancelCalibration();
            callback.onGyroCalibrated(new GyroCalibrator.Result(GyroCalibrator.Status.NO_DATA, null, null));
            return false;
        }
        if (calibrationHandler == null) calibrationHandler = new Handler(Looper.getMainLooper());
        // Let the tap on the button settle before sampling.
        calibrationHandler.postDelayed(() -> {
            synchronized (GyroController.this) {
                if (calibrationListener == sensorListener) collecting[0] = true;
            }
        }, CALIBRATION_SETTLE_MS);
        calibrationHandler.postDelayed(() -> {
            GyroCalibrator.Result result;
            synchronized (GyroController.this) {
                if (calibrationListener != sensorListener) return;
                cancelCalibration();
                result = calibrator.result();
            }
            callback.onGyroCalibrated(result);
        }, CALIBRATION_SETTLE_MS + CALIBRATION_WINDOW_MS);
        return true;
    }

    synchronized void cancelCalibration() {
        if (calibrationListener != null && sensorManager != null) sensorManager.unregisterListener(calibrationListener);
        calibrationListener = null;
        if (calibrationHandler != null) calibrationHandler.removeCallbacksAndMessages(null);
    }

    /** Turns any supported tilt sensor event into a unit device-frame up vector. */
    static final class UpExtractor {
        private final float[] filtered = new float[3];
        private boolean hasFiltered;

        boolean extract(int type, float[] values, float[] out) {
            if (values == null) return false;
            if (isRotationVector(type)) return deviceUpFromRotationVector(values, out);
            if (type != Sensor.TYPE_GRAVITY && type != Sensor.TYPE_ACCELEROMETER) return false;
            if (values.length < 3 || !Float.isFinite(values[0]) || !Float.isFinite(values[1])
                    || !Float.isFinite(values[2])) return false;
            out[0] = values[0];
            out[1] = values[1];
            out[2] = values[2];
            if (!normalize(out)) return false;
            if (type == Sensor.TYPE_ACCELEROMETER) {
                if (!hasFiltered) {
                    System.arraycopy(out, 0, filtered, 0, 3);
                    hasFiltered = true;
                } else {
                    for (int i = 0; i < 3; i++) filtered[i] += ACCELEROMETER_UP_FILTER * (out[i] - filtered[i]);
                }
                System.arraycopy(filtered, 0, out, 0, 3);
                return normalize(out);
            }
            return true;
        }

        void reset() { hasFiltered = false; }
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {
        // No action required. Android's calibrated gyroscope already compensates sensor bias.
    }

    float[] mapAndFilterRates(float rawX, float rawY, int rotation) {
        float x;
        float y;
        switch (rotation) {
            case Surface.ROTATION_90:
                x = rawY;
                y = -rawX;
                break;
            case Surface.ROTATION_180:
                x = -rawX;
                y = -rawY;
                break;
            case Surface.ROTATION_270:
                x = -rawY;
                y = rawX;
                break;
            case Surface.ROTATION_0:
            default:
                x = rawX;
                y = rawY;
                break;
        }

        if (settings.getInvertX()) x = -x;
        if (settings.getInvertY()) y = -y;

        float magnitude = (float)Math.hypot(x, y);
        float threshold = settings.getSteadyingDegreesPerSecond() / RADIANS_TO_DEGREES;
        if (magnitude <= threshold || magnitude == 0f) return new float[]{0f, 0f};
        float scale = (magnitude - threshold) / magnitude;
        return new float[]{x * scale, y * scale};
    }

    static float[] applyStickAntiDeadzone(float x, float y, float antiDeadzone) {
        float magnitude = (float)Math.hypot(x, y);
        if (magnitude == 0f) return new float[]{0f, 0f};
        float clampedMagnitude = Math.min(1f, magnitude);
        float remapped = antiDeadzone + (1f - antiDeadzone) * clampedMagnitude;
        float scale = remapped / magnitude;
        return new float[]{clamp(x * scale), clamp(y * scale)};
    }

    float[] applyStickResponse(float x, float y, long timestampNs) {
        float[] stick = applyStickAntiDeadzone(x, y, settings.getStickAntiDeadzone());
        return settings.getSmoothingMilliseconds() > 0f
                ? smoothRates(stick[0], stick[1], timestampNs)
                : stick;
    }

    static float tiltAngleToStick(
            float angle,
            float center,
            float fullScaleDegrees,
            float deadzoneDegrees,
            boolean invert) {
        float delta = (float)Math.IEEEremainder(angle - center, Math.PI * 2.0);
        float magnitude = Math.abs(delta);
        float deadzone = deadzoneDegrees / RADIANS_TO_DEGREES;
        if (magnitude <= deadzone) return 0f;
        float fullScale = fullScaleDegrees / RADIANS_TO_DEGREES;
        float adjusted = Math.copySign(magnitude - deadzone, delta);
        float value = adjusted / (fullScale - deadzone);
        return clamp(invert ? -value : value);
    }

    int[] integrateMouse(float rateX, float rateY, float seconds) {
        mouseRemainderX += rateX * seconds * MOUSE_PIXELS_PER_RADIAN * settings.getSensitivity();
        mouseRemainderY += rateY * seconds * MOUSE_PIXELS_PER_RADIAN
                * settings.getSensitivity() * settings.getVerticalScale();
        int deltaX = (int)mouseRemainderX;
        int deltaY = (int)mouseRemainderY;
        mouseRemainderX -= deltaX;
        mouseRemainderY -= deltaY;
        return new int[]{deltaX, deltaY};
    }

    float[] smoothRates(float rateX, float rateY, long timestampNs) {
        float smoothingMs = settings.getSmoothingMilliseconds();
        long previousTimestampNs = lastSmoothingTimestampNs;
        lastSmoothingTimestampNs = timestampNs;
        if (smoothingMs <= 0f || !hasSmoothedRates || previousTimestampNs == 0L) {
            hasSmoothedRates = true;
            smoothedRateX = rateX;
            smoothedRateY = rateY;
            return new float[]{rateX, rateY};
        }

        float seconds = (timestampNs - previousTimestampNs) * 1.0e-9f;
        if (!(seconds > 0f) || seconds > MAX_SMOOTHING_DELTA_SECONDS) {
            smoothedRateX = rateX;
            smoothedRateY = rateY;
            return new float[]{rateX, rateY};
        }

        float timeConstantSeconds = smoothingMs * 0.001f;
        float alpha = 1f - (float)Math.exp(-seconds / timeConstantSeconds);
        smoothedRateX += alpha * (rateX - smoothedRateX);
        smoothedRateY += alpha * (rateY - smoothedRateY);
        return new float[]{smoothedRateX, smoothedRateY};
    }

    private boolean shouldRun() {
        return attached && foreground && gameplayActive && !overlaySuppressed && !editMode
                && hasProfile && desiredSensor() != null
                && settings.getMode() != GyroSettings.MODE_DISABLED
                && isActivationSatisfied();
    }

    private boolean isTiltSteeringActive() {
        return settings.getTiltSteeringEnabled()
                && settings.getMode() != GyroSettings.MODE_MOUSE
                && settings.getMode() != GyroSettings.MODE_DISABLED
                && orientationSensor != null;
    }

    private Sensor desiredSensor() {
        return isTiltSteeringActive() ? orientationSensor : gyroscopeSensor;
    }

    private boolean isActivationSatisfied() {
        switch (settings.getActivationMode()) {
            case GyroSettings.ACTIVATION_HOLD:
                return modifierPressed;
            case GyroSettings.ACTIVATION_TOGGLE:
                return toggleActive;
            case GyroSettings.ACTIVATION_RATCHET:
                return !modifierPressed;
            case GyroSettings.ACTIVATION_ALWAYS:
            default:
                return true;
        }
    }

    private void updateRegistration() {
        if (!shouldRun()) {
            unregister();
            return;
        }
        if (registered) {
            publishActiveState();
            return;
        }
        resetMotionState();
        Sensor sensor = desiredSensor();
        registered = sensor != null && sensorManager.registerListener(this, sensor, SENSOR_PERIOD_US);
        registeredSensor = registered ? sensor : null;
        publishActiveState();
    }

    private void unregister() {
        if (sensorManager != null && registered && registeredSensor != null) {
            sensorManager.unregisterListener(this, registeredSensor);
        }
        registered = false;
        registeredSensor = null;
        resetMotionState();
        publishActiveState();
    }

    private void publishActiveState() {
        if (reportedActive == registered) return;
        reportedActive = registered;
        listener.onGyroActiveChanged(registered);
    }

    private void clearOutput() {
        resetMotionState();
        if (settings.getMode() == GyroSettings.MODE_LEFT_STICK) {
            listener.onGyroStick(0f, 0f, false);
        } else if (settings.getMode() == GyroSettings.MODE_RIGHT_STICK) {
            listener.onGyroStick(0f, 0f, true);
        }
    }

    private void resetMotionState() {
        lastTimestampNs = 0L;
        lastSmoothingTimestampNs = 0L;
        mouseRemainderX = 0.0;
        mouseRemainderY = 0.0;
        hasSmoothedRates = false;
        smoothedRateX = 0f;
        smoothedRateY = 0f;
        upExtractor.reset();
        hasDispatchedStick = false;
        lastDispatchedStickX = 0;
        lastDispatchedStickY = 0;
        lastDispatchedRightStick = false;
        lastStickOutputTimestampNs = 0L;
    }

    private static float clamp(float value) {
        return Math.max(-1f, Math.min(1f, value));
    }
}
