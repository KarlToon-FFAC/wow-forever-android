package com.winlator.inputcontrols;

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
}
