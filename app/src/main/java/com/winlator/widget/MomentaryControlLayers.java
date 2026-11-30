package com.winlator.widget;

import com.winlator.inputcontrols.ControlLayer;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/** The most recently pressed modifier wins until its own pointer or key lifts. */
final class MomentaryControlLayers {
    // An Integer is a touch pointer ID; a Long is a device ID paired with a volume key code.
    private final Map<Number, ControlLayer> held = new LinkedHashMap<>();
    // A focus change or disabling the setting can reset the layer before Android sends KEY_UP.
    private final Map<Long, Long> capturedKeys = new HashMap<>();

    ControlLayer active() {
        if (held.isEmpty()) return ControlLayer.BASE;
        ControlLayer layer = ControlLayer.BASE;
        for (ControlLayer target : held.values()) layer = target;
        return layer;
    }

    ControlLayer physicalLayer() {
        ControlLayer layer = ControlLayer.BASE;
        for (Map.Entry<Number, ControlLayer> entry : held.entrySet()) {
            if (entry.getKey() instanceof Long) layer = entry.getValue();
        }
        return layer;
    }

    void pressTouch(int pointerId, ControlLayer target) {
        held.putIfAbsent(pointerId, target);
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
        held.put(key, target);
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
        for (Long key : capturedKeys.keySet()) held.remove(key);
    }

    void clear() {
        held.clear();
    }
}
