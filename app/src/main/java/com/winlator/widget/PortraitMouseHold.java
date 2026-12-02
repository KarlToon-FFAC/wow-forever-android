package com.winlator.widget;

import android.os.Handler;
import android.os.Looper;

import com.winlator.xserver.Pointer;

import java.util.function.BiConsumer;

/** Reports when a hold can start a drag and when the mouse button is actually down. */
final class PortraitMouseHold {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final BiConsumer<Pointer.Button, Boolean> onChanged;
    private Pointer.Button button;
    private boolean ready, pressed;
    private final Runnable showReady = () -> {
        ready = true;
        onReady();
    };

    PortraitMouseHold(BiConsumer<Pointer.Button, Boolean> onChanged) {
        this.onChanged = onChanged;
    }

    void schedule(Pointer.Button button, long deadline) {
        clear();
        this.button = button;
        handler.postAtTime(showReady, deadline);
    }

    private void onReady() {
        onChanged.accept(button, false);
    }

    void pressed(Pointer.Button button) {
        handler.removeCallbacks(showReady);
        this.button = button;
        ready = false;
        pressed = true;
        onChanged.accept(button, true);
    }

    Pointer.Button visibleButton() {
        return ready || pressed ? button : null;
    }

    boolean isPressed() {
        return pressed;
    }

    void clear() {
        handler.removeCallbacks(showReady);
        boolean wasVisible = visibleButton() != null;
        button = null;
        ready = false;
        pressed = false;
        if (wasVisible) onChanged.accept(null, false);
    }
}
