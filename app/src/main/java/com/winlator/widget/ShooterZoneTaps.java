package com.winlator.widget;

import android.util.SparseArray;
import com.winlator.inputcontrols.Binding;

/** A bound empty zone remains a tap until motion crosses touch slop. */
final class ShooterZoneTaps {
    private static final long MAX_TAP_MS = 250;

    private static final class Contact {
        final float x, y;
        final long time;
        Binding binding;

        Contact(float x, float y, long time, Binding binding) {
            this.x = x;
            this.y = y;
            this.time = time;
            this.binding = binding;
        }
    }

    private final SparseArray<Contact> contacts = new SparseArray<>(2);

    void start(int id, float x, float y, long time, Binding binding) {
        if (binding != Binding.NONE) contacts.put(id, new Contact(x, y, time, binding));
        else contacts.remove(id);
    }

    boolean tracks(int id) { return contacts.get(id) != null; }

    void move(int id, float x, float y, int slop) {
        Contact c = contacts.get(id);
        if (c != null && Math.hypot(x - c.x, y - c.y) > slop) contacts.remove(id);
    }

    Binding finish(int id, float x, float y, long time, int slop, boolean canceled) {
        move(id, x, y, slop);
        Contact c = contacts.get(id);
        contacts.remove(id);
        return !canceled && c != null && time >= c.time && time - c.time <= MAX_TAP_MS ? c.binding : Binding.NONE;
    }

    // Keep the jitter guard alive until drag begins, but never fire this touch on lift.
    void suppressPendingTaps() {
        for (int i = 0; i < contacts.size(); i++) contacts.valueAt(i).binding = Binding.NONE;
    }

    void clear() { contacts.clear(); }
}
