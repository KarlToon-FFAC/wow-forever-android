package com.winlator.widget;

import android.util.SparseIntArray;
import android.view.MotionEvent;
import android.view.View;

/** Presents background fingers as a separate gesture even when a control owns the first finger. */
final class TouchpadPointerRouter {
    // TouchpadView also uses these local IDs to index its simulated mouse fingers.
    private final SparseIntArray localIds = new SparseIntArray();
    private long downTime;
    private int[] indices = new int[0];
    private MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[0];
    private MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[0];

    boolean hasPointers() {
        return localIds.size() > 0;
    }

    void clear() {
        localIds.clear();
    }

    void down(View touchpad, MotionEvent event) {
        if (!hasPointers()) downTime = event.getActionMasked() == MotionEvent.ACTION_DOWN
                ? event.getDownTime() : event.getEventTime();
        int localId = 0;
        while (localIds.indexOfValue(localId) >= 0) localId++;
        localIds.put(event.getPointerId(event.getActionIndex()), localId);
        dispatch(touchpad, event);
    }

    void move(View touchpad, MotionEvent event) {
        if (hasPointers()) dispatch(touchpad, event);
    }

    void up(View touchpad, MotionEvent event) {
        int id = event.getPointerId(event.getActionIndex());
        if (localIds.indexOfKey(id) < 0) return;
        dispatch(touchpad, event);
        localIds.delete(id);
    }

    private void dispatch(View touchpad, MotionEvent event) {
        ensureCapacity(localIds.size());
        int count = 0;
        int actionIndex = 0;
        boolean identical = downTime == event.getDownTime() && localIds.size() == event.getPointerCount();
        for (int i = 0; i < event.getPointerCount(); i++) {
            int id = event.getPointerId(i);
            int localId = localIds.get(id, -1);
            if (localId < 0) continue;
            if (i == event.getActionIndex()) actionIndex = count;
            indices[count++] = i;
            if (localId != id) identical = false;
        }
        if (count == 0) return;

        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            action = count == 1 ? MotionEvent.ACTION_DOWN : action | (actionIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
        } else if (action == MotionEvent.ACTION_POINTER_UP) {
            if (count > 1) action |= actionIndex << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
            else action = (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0 ? MotionEvent.ACTION_CANCEL : MotionEvent.ACTION_UP;
        }
        if (identical && action == event.getAction()) {
            touchpad.onTouchEvent(event);
            return;
        }

        for (int i = 0; i < count; i++) {
            event.getPointerProperties(indices[i], properties[i]);
            properties[i].id = localIds.get(properties[i].id);
        }
        int history = event.getHistorySize();
        copyCoords(event, count, history == 0 ? -1 : 0);
        MotionEvent filtered = MotionEvent.obtain(downTime, history == 0 ? event.getEventTime() : event.getHistoricalEventTime(0),
                action, count, properties, coords, event.getMetaState(), event.getButtonState(),
                event.getXPrecision(), event.getYPrecision(), event.getDeviceId(), event.getEdgeFlags(),
                event.getSource(), event.getFlags());
        try {
            for (int sample = 1; sample <= history; sample++) {
                boolean latest = sample == history;
                copyCoords(event, count, latest ? -1 : sample);
                filtered.addBatch(latest ? event.getEventTime() : event.getHistoricalEventTime(sample), coords, event.getMetaState());
            }
            touchpad.onTouchEvent(filtered);
        } finally {
            filtered.recycle();
        }
    }

    private void copyCoords(MotionEvent event, int count, int historyIndex) {
        for (int i = 0; i < count; i++) {
            if (historyIndex < 0) event.getPointerCoords(indices[i], coords[i]);
            else event.getHistoricalPointerCoords(indices[i], historyIndex, coords[i]);
        }
    }

    private void ensureCapacity(int count) {
        if (indices.length >= count) return;
        indices = new int[count];
        properties = new MotionEvent.PointerProperties[count];
        coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            coords[i] = new MotionEvent.PointerCoords();
        }
    }
}
