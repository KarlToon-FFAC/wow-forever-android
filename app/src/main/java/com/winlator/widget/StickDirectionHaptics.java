package com.winlator.widget;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.View;

/** Direction detents for a movement stick. View-local state avoids pooling or timers on pointer moves. */
final class StickDirectionHaptics {
    private final View view;
    private Vibrator vibrator;
    private int primitive;
    private boolean enabled;
    private int pointer = -1;
    private int sector = -1;
    private long lastPulse = -100;

    StickDirectionHaptics(View view) { this.view = view; }

    void setEnabled(boolean value) {
        enabled = value;
        pointer = sector = -1;
        if (!enabled || Build.VERSION.SDK_INT < 31) return;
        vibrator = (Vibrator)view.getContext().getSystemService(Context.VIBRATOR_SERVICE);
        primitive = 0;
        if (vibrator != null && vibrator.hasVibrator()) {
            int lowTick = VibrationEffect.Composition.PRIMITIVE_LOW_TICK;
            int tick = VibrationEffect.Composition.PRIMITIVE_TICK;
            if (vibrator.areAllPrimitivesSupported(lowTick)) primitive = lowTick;
            else if (vibrator.areAllPrimitivesSupported(tick)) primitive = tick;
        }
    }

    void release(int id) {
        if (pointer == id) pointer = sector = -1;
    }

    void move(int id, float x, float y) {
        if (!enabled || id < 0) return;
        if (pointer != id) { pointer = id; sector = -1; }
        int next = direction(x, y, sector);
        if (next == sector) return;
        if (next < 0) { sector = -1; return; }
        long now = SystemClock.uptimeMillis();
        if (now - lastPulse < 85) return;
        sector = next;
        lastPulse = now;
        if (Build.VERSION.SDK_INT >= 31 && primitive != 0) {
            if (!view.isHapticFeedbackEnabled() || Settings.System.getInt(view.getContext().getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) return;
            vibrator.vibrate(VibrationEffect.startComposition().addPrimitive(primitive, next == 0 ? .42f : .18f).compose());
        } else {
            view.performHapticFeedback(next == 0 ? HapticFeedbackConstants.VIRTUAL_KEY : HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    static int direction(float x, float y, int previous) {
        float radiusSquared = x * x + y * y;
        if (radiusSquared < .22f * .22f) return -1;
        if (radiusSquared < .35f * .35f) return previous;
        double angle = Math.toDegrees(Math.atan2(x, -y));
        if (previous >= 0 && Math.abs(Math.IEEEremainder(angle - previous * 45.0, 360.0)) < 29) return previous;
        return (int)(Math.round(angle / 45.0) + 8) % 8;
    }
}
