package com.winlator.widget;

import android.util.SparseArray;
import com.winlator.inputcontrols.Binding;

/**
 * Empty left/right shooter zones remain a tap until motion crosses touch slop.
 * Landscape may bind both a single-tap and a double-tap action for the same zone.
 */
final class ShooterZoneTaps {
    private static final long MAX_TAP_MS = 250;

    private static final class Contact {
        final float x, y;
        final long time;
        final int zone; // 0 left, 1 right
        Binding single;
        Binding doubleTap;

        Contact(float x, float y, long time, int zone, Binding single, Binding doubleTap) {
            this.x = x;
            this.y = y;
            this.time = time;
            this.zone = zone;
            this.single = single;
            this.doubleTap = doubleTap;
        }
    }

    private final SparseArray<Contact> contacts = new SparseArray<>(2);
    private final QuadrantDoubleTap doubleTaps;

    ShooterZoneTaps(float doubleTapSlopPx) {
        doubleTaps = new QuadrantDoubleTap(doubleTapSlopPx);
    }

    void start(int id, float x, float y, long time, int zone, Binding single, Binding doubleTap) {
        if (single == Binding.NONE && doubleTap == Binding.NONE) {
            contacts.remove(id);
            return;
        }
        contacts.put(id, new Contact(x, y, time, zone, single, doubleTap));
    }

    boolean tracks(int id) { return contacts.get(id) != null; }

    void move(int id, float x, float y, int slop) {
        Contact c = contacts.get(id);
        if (c != null && Math.hypot(x - c.x, y - c.y) > slop) {
            contacts.remove(id);
            doubleTaps.reset(c.zone);
        }
    }

    /** Resulting binding to fire, or NONE. */
    Binding finish(int id, float x, float y, long time, int slop, boolean canceled) {
        move(id, x, y, slop);
        Contact c = contacts.get(id);
        contacts.remove(id);
        if (canceled || c == null || time < c.time || time - c.time > MAX_TAP_MS) {
            if (c != null) doubleTaps.reset(c.zone);
            return Binding.NONE;
        }
        if (c.doubleTap != Binding.NONE) {
            boolean isDouble = doubleTaps.onTap(c.zone, c.x, c.y, c.time, time);
            if (isDouble) return c.doubleTap;
            if (c.single != Binding.NONE) return c.single;
            return Binding.NONE;
        }
        return c.single != Binding.NONE ? c.single : Binding.NONE;
    }

    void suppressPendingTaps() {
        for (int i = 0; i < contacts.size(); i++) {
            Contact c = contacts.valueAt(i);
            c.single = Binding.NONE;
            c.doubleTap = Binding.NONE;
        }
        doubleTaps.clear();
    }

    void clear() {
        contacts.clear();
        doubleTaps.clear();
    }
}
