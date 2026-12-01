package com.winlator.widget;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.SparseArray;
import android.view.ViewConfiguration;

import com.winlator.inputcontrols.ControlElement;
import java.util.ArrayList;
import java.util.List;

/** An in-view panel stack. Every drawn control and input stream uses the game's existing controls view. */
final class LayoutMenuCanvas {
    static final int MAX_DEPTH = 2;
    private final InputControlsView view;
    private final List<ControlElement> open = new ArrayList<>(MAX_DEPTH);
    private final SparseArray<Tap> taps = new SparseArray<>();
    private List<ControlElement> routedControls;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int slop;
    private final float density;

    private static final class Tap {
        final ControlElement menu;
        final boolean back;
        final float x, y;
        boolean moved;
        Tap(ControlElement menu, boolean back, float x, float y) {
            this.menu = menu; this.back = back; this.x = x; this.y = y;
        }
    }

    LayoutMenuCanvas(InputControlsView view) {
        this.view = view;
        density = view.getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    }

    void invalidateControls() { routedControls = null; }
    List<ControlElement> inputTargets() {
        if (open.isEmpty()) return view.getProfile().canvasElements("");
        if (routedControls == null) {
            routedControls = new ArrayList<>(view.getProfile().canvasElements(""));
            for (ControlElement menu : open) routedControls.addAll(view.getProfile().canvasElements(menu.getLayoutMenuId()));
        }
        return routedControls;
    }
    int depth() { return open.size(); }
    ControlElement current() { return open.isEmpty() ? null : open.get(open.size() - 1); }
    String currentId() { return current() != null ? current().getLayoutMenuId() : ""; }
    private Rect bounds(ControlElement menu) {
        int w = view.getWidth(), h = view.getHeight();
        int width = Math.round(w * (menu.getMenuWidthPercent() / 100f));
        int height = Math.round(h * (menu.getMenuHeightPercent() / 100f));
        int x = (w - width) / 2, y = (h - height) / 2;
        return new Rect(x, y, x + width, y + height);
    }
    Rect content(ControlElement menu) {
        Rect r = bounds(menu);
        r.top += Math.min(Math.round(40 * density), r.height() / 3);
        return r;
    }
    Rect editingBounds() {
        return current() == null ? new Rect(0, 0, view.getMaxWidth(), view.getMaxHeight()) : content(current());
    }

    boolean enter(ControlElement menu) {
        if (menu == null || !menu.isLayoutMenu() || view.getProfile() == null) return false;
        int level = 0;
        if (!menu.getParentCanvasId().isEmpty()) {
            if (open.isEmpty() || !open.get(0).getLayoutMenuId().equals(menu.getParentCanvasId())) return false;
            level = 1;
        }
        if (!view.getProfile().canvasElements(menu.getParentCanvasId()).contains(menu)) return false;
        boolean toggle = open.size() > level && open.get(level) == menu;
        popTo(level);
        if (!toggle) open.add(menu);
        view.menuPageChanged();
        return true;
    }

    void popTo(int depth) {
        if (open.size() <= depth) return;
        taps.clear();
        while (open.size() > depth) {
            ControlElement menu = open.remove(open.size() - 1);
            if (view.getProfile() != null) {
                for (ControlElement child : view.getProfile().canvasElements(menu.getLayoutMenuId())) {
                    view.cancelMenuControl(child);
                }
            }
        }
        view.menuPageChanged();
    }

    void reconcileLayers() {
        for (int i = 0; i < open.size(); i++) {
            if (!view.isInCurrentLayer(open.get(i))) { popTo(i); break; }
        }
    }
    void cancelTaps() { taps.clear(); }

    void placeNewControl(ControlElement element) {
        Rect body = editingBounds();
        int w = element.getBoundingBox().width(), h = element.getBoundingBox().height();
        // Prefer the center, then the closest free grid location. The openers remain live on top.
        int bestX = body.centerX(), bestY = body.centerY();
        double best = Double.MAX_VALUE;
        int step = Math.max(1, view.getSnappingSize());
        Rect box = new Rect();
        for (int y = body.top + h/2; y <= body.bottom - h/2; y += step) {
            for (int x = body.left + w/2; x <= body.right - w/2; x += step) {
                double distance = Math.hypot(x-body.centerX(), y-body.centerY());
                if (distance >= best) continue;
                box.set(x-w/2, y-h/2, x+(w+1)/2, y+(h+1)/2);
                if (intersectsControls(box, open) || intersectsControls(box, view.getProfile().canvasElements(currentId()))) continue;
                best = distance;
                bestX = x;
                bestY = y;
            }
        }
        element.setX(bestX);
        element.setY(bestY);
        element.saveCanvasPosition(body);
    }

    private boolean intersectsControls(Rect bounds, List<ControlElement> controls) {
        for (ControlElement other : controls) {
            if (view.isInCurrentLayer(other) && Rect.intersects(bounds, other.getBoundingBox())) return true;
        }
        return false;
    }

    void draw(Canvas canvas) {
        for (ControlElement menu : open) {
            Rect frame = bounds(menu), body = content(menu);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xf21b202b);
            canvas.drawRoundRect(frame.left, frame.top, frame.right, frame.bottom, 8*density, 8*density, paint);
            paint.setColor(0xff41495a);
            canvas.drawRect(frame.left, frame.top, frame.right, body.top, paint);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(Math.min(15*density, (body.top-frame.top)*.55f));
            int saved = canvas.save();
            canvas.clipRect(frame.left, frame.top, frame.right, body.top);
            canvas.drawText("‹   " + menu.getText(), frame.left+10*density,
                    (frame.top+body.top-paint.ascent()-paint.descent())/2f, paint);
            canvas.restoreToCount(saved);
            saved = canvas.save();
            canvas.clipRect(body);
            for (ControlElement element : view.getProfile().canvasElements(menu.getLayoutMenuId())) {
                if (!view.isInCurrentLayer(element)) continue;
                element.projectIntoCanvas(body);
                element.draw(canvas);
            }
            canvas.restoreToCount(saved);
        }
        if (!view.isEditMode()) {
            for (ControlElement menu : open) {
                Rect r = menu.getBoundingBox();
                paint.setColor(0xff26384a);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, 6*density, 6*density, paint);
                menu.draw(canvas);
                paint.setColor(0xffa0dcff);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2*density);
                canvas.drawRoundRect(r.left, r.top, r.right, r.bottom, 6*density, 6*density, paint);
            }
        }
    }

    boolean down(int id, float x, float y) {
        // Match the draw order. Even an opener covered by its own canvas can close it.
        for (int i = open.size()-1; i >= 0; i--) {
            ControlElement menu = open.get(i);
            if (menu.containsPoint(x, y)) {
                taps.put(id, new Tap(menu, true, x, y));
                return true;
            }
        }
        String parent = "";
        boolean inside = false;
        Rect body = null;
        for (int i = open.size()-1; i >= 0; i--) {
            ControlElement menu = open.get(i);
            Rect frame = bounds(menu);
            if (!frame.contains((int)x, (int)y)) continue;
            body = content(menu);
            if (y < body.top) {
                taps.put(id, new Tap(menu, true, x, y));
                return true;
            }
            parent = menu.getLayoutMenuId();
            inside = true;
            break;
        }
        List<ControlElement> elements = view.getProfile().canvasElements(parent);
        for (ControlElement e : elements) {
            if (!view.isInCurrentLayer(e)) continue;
            if (body != null) e.projectIntoCanvas(body);
            if (e.isLayoutMenu() && e.containsPoint(x,y)) {
                taps.put(id, new Tap(e, false, x, y));
                return true;
            }
        }
        if (inside) view.menuControlDown(id, x, y, elements);
        return inside;
    }

    boolean move(int id, float x, float y) {
        Tap tap = taps.get(id);
        if (tap == null) return false;
        if (Math.hypot(x-tap.x, y-tap.y) > slop) tap.moved = true;
        return true;
    }

    boolean up(int id, float x, float y, boolean canceled) {
        Tap tap = taps.get(id);
        if (tap == null) return false;
        move(id, x, y);
        taps.remove(id);
        if (canceled || tap.moved || !view.isInCurrentLayer(tap.menu)) return true;
        if (tap.back) {
            int index = open.indexOf(tap.menu);
            if (index >= 0) popTo(index);
        } else enter(tap.menu);
        return true;
    }
}
