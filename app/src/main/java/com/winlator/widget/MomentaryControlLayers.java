package com.winlator.widget;

import com.winlator.inputcontrols.ControlLayer;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** Shares mode transitions between an on-screen key and either volume key. */
final class MomentaryControlLayers {
    // An Integer is a touch pointer ID; a Long is a device ID paired with a volume key code.
    private final Map<Number, ControlLayer> held = new LinkedHashMap<>();
    // A focus change or disabling the setting can reset the layer before Android sends KEY_UP.
    private final Map<Long, Long> capturedKeys = new HashMap<>();

    private boolean toggle;
    private ControlLayer selected = ControlLayer.BASE;
    private ControlLayer latched = ControlLayer.BASE;
    private boolean latchedByVolume;
    private boolean latchedByModeKey;

    void setToggle(boolean enabled) {
        if (enabled == toggle) return;
        clear();
        toggle = enabled;
    }

    boolean isLatched(ControlLayer target) {
        return toggle && latched == target && latchedByModeKey;
    }

    void selectLayer(ControlLayer target) {
        ControlLayer next = (target == null || target == ControlLayer.SHARED) ? ControlLayer.BASE : target;
        selected = next;
        if (toggle) {
            latched = next;
            latchedByVolume = false;
            latchedByModeKey = false;
        }
    }

    ControlLayer active() {
        if (toggle) return latched;
        if (held.isEmpty()) return selected;
        ControlLayer layer = selected;
        for (ControlLayer target : held.values()) layer = target;
        return layer;
    }

    /** Only momentary/volume-triggered A/B layers intercept upper-screen portrait touches. */
    ControlLayer volumeTouchLayer() {
        if (toggle) {
            return latchedByModeKey && (latched == ControlLayer.A || latched == ControlLayer.B)
                    ? latched : ControlLayer.BASE;
        }
        if (held.isEmpty()) return ControlLayer.BASE;
        ControlLayer top = ControlLayer.BASE;
        for (ControlLayer target : held.values()) top = target;
        return (top == ControlLayer.A || top == ControlLayer.B) ? top : ControlLayer.BASE;
    }

    boolean hasTransientHolds() {
        return !held.isEmpty() || latchedByVolume || latchedByModeKey;
    }

    void releaseTransientHolds() {
        held.clear();
        if (latchedByVolume || latchedByModeKey) {
            latched = selected;
            latchedByVolume = false;
            latchedByModeKey = false;
        }
    }

    private void press(Number id, ControlLayer target) {
        if (toggle) {
            if (latchedByModeKey && latched == target) {
                latched = selected;
                latchedByVolume = false;
                latchedByModeKey = false;
            } else {
                latched = target;
                latchedByVolume = id instanceof Long;
                latchedByModeKey = true;
            }
        } else {
            held.putIfAbsent(id, target);
        }
    }

    void pressTouch(int pointerId, ControlLayer target) {
        press(pointerId, target);
    }

    void releaseTouch(int pointerId) {
        held.remove(pointerId);
    }

    boolean volumeDown(long key, long downTime, boolean repeat, boolean enabled, ControlLayer target) {
        Long capturedAt = capturedKeys.get(key);
        if (capturedAt != null && capturedAt == downTime) return true;
        if (repeat) return false;
        // A fresh DOWN supersedes a press whose UP was lost while another window had focus.
        held.remove(key);
        capturedKeys.remove(key);
        if (!enabled) return false;
        capturedKeys.put(key, downTime);
        press(key, target);
        return true;
    }

    boolean volumeUp(long key, long downTime) {
        Long capturedAt = capturedKeys.get(key);
        if (capturedAt == null || capturedAt != downTime) return false;
        capturedKeys.remove(key);
        held.remove(key);
        return true;
    }

    void releaseVolumeKeys() {
        if (latchedByVolume) {
            latched = selected;
            latchedByVolume = false;
            latchedByModeKey = latched != selected;
        }
        for (Long key : capturedKeys.keySet()) held.remove(key);
    }

    void clear() {
        held.clear();
        selected = ControlLayer.BASE;
        latched = ControlLayer.BASE;
        latchedByVolume = false;
        latchedByModeKey = false;
    }
}
