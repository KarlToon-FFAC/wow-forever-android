package com.winlator.inputcontrols;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;

public enum ControlLayer {
    SHARED, BASE, A, B, C, D;

    public boolean isSwitchable() {
        return this != SHARED;
    }

    public static ControlLayer fromProfile(String name, ControlLayer fallback) {
        for (ControlLayer layer : values()) {
            if (layer.name().equals(name)) return layer;
        }
        return fallback;
    }

    /** Normalizes a layer set so every control has at least one layer and SHARED stays mutually exclusive. */
    public static EnumSet<ControlLayer> normalize(Collection<ControlLayer> layers) {
        EnumSet<ControlLayer> set = EnumSet.noneOf(ControlLayer.class);
        if (layers != null) {
            for (ControlLayer layer : layers) {
                if (layer != null) set.add(layer);
            }
        }
        if (set.isEmpty() || set.contains(SHARED)) return EnumSet.of(SHARED);
        return set;
    }

    /** Toggles one layer in a UI selection while enforcing mutual exclusivity between SHARED and other layers. */
    public static EnumSet<ControlLayer> toggleSelection(Set<ControlLayer> current, ControlLayer tapped) {
        if (tapped == null) {
            return (current == null || current.isEmpty())
                    ? EnumSet.noneOf(ControlLayer.class)
                    : EnumSet.copyOf(current);
        }
        if (tapped == SHARED) {
            if (current != null && current.size() == 1 && current.contains(SHARED)) {
                return EnumSet.noneOf(ControlLayer.class);
            }
            return EnumSet.of(SHARED);
        }
        EnumSet<ControlLayer> next = EnumSet.noneOf(ControlLayer.class);
        if (current != null) {
            for (ControlLayer layer : current) {
                if (layer != null && layer != SHARED) next.add(layer);
            }
        }
        if (!next.add(tapped)) next.remove(tapped);
        return next;
    }
}
