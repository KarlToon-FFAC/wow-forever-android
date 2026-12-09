package com.winlator.widget;

import android.graphics.RectF;

import app.gamenative.data.LandscapeJoystickRect;
import app.gamenative.data.ShooterModeConfig;

/**
 * Landscape shooter hit testing: axis-aligned rectangles for left / right joystick zones.
 * Legacy sector radius migrates to a bottom-corner square of side R = fraction × short side.
 */
final class LandscapeShooterCorners {
    private LandscapeShooterCorners() {}

    /**
     * Derive a bottom-corner square from the legacy sector radius.
     * @param radiusFraction fraction of the short side (typically 0.15..1)
     * @param left true for lower-left corner, false for lower-right
     */
    static RectF fromRadius(int width, int height, boolean left, float radiusFraction) {
        if (width <= 0 || height <= 0) return new RectF();
        float radius = Math.min(width, height) * clampRadius(radiusFraction);
        if (left) {
            return clamp(new RectF(0f, height - radius, radius, height), width, height);
        }
        return clamp(new RectF(width - radius, height - radius, width, height), width, height);
    }

    static LandscapeJoystickRect fractionsFromRadius(int width, int height, boolean left, float radiusFraction) {
        return toFractions(fromRadius(width, height, left, radiusFraction), width, height);
    }

    static RectF fromFractions(int width, int height, LandscapeJoystickRect rect) {
        if (width <= 0 || height <= 0 || rect == null || !rect.isValid()) return new RectF();
        return clamp(new RectF(
                rect.getLeft() * width,
                rect.getTop() * height,
                rect.getRight() * width,
                rect.getBottom() * height
        ), width, height);
    }

    static LandscapeJoystickRect toFractions(RectF rect, int width, int height) {
        if (width <= 0 || height <= 0 || rect == null) {
            return new LandscapeJoystickRect(0f, 0f, 0f, 0f);
        }
        return LandscapeJoystickRect.clamp(new LandscapeJoystickRect(
                rect.left / width,
                rect.top / height,
                rect.right / width,
                rect.bottom / height
        ));
    }

    static RectF resolve(int width, int height, boolean left, ShooterModeConfig config) {
        if (config == null) {
            return fromRadius(width, height, left, ShooterModeConfig.DEFAULT_LANDSCAPE_CORNER_RADIUS);
        }
        LandscapeJoystickRect stored = left
                ? config.getLandscapeLeftJoystickRect()
                : config.getLandscapeRightJoystickRect();
        if (stored != null && stored.isValid()) {
            return fromFractions(width, height, stored);
        }
        return fromRadius(width, height, left, config.getLandscapeCornerRadius());
    }

    static boolean contains(float x, float y, RectF rect) {
        if (rect == null) return false;
        float w = rect.right - rect.left;
        float h = rect.bottom - rect.top;
        return w > 0f && h > 0f
                && x >= rect.left && x < rect.right
                && y >= rect.top && y < rect.bottom;
    }

    static boolean sideEnabled(boolean left, ShooterModeConfig config) {
        String sides = config != null
                ? config.getLandscapeJoystickSides()
                : ShooterModeConfig.JOYSTICK_SIDES_BOTH;
        if (ShooterModeConfig.JOYSTICK_SIDES_BOTH.equals(sides)) return true;
        return left
                ? ShooterModeConfig.JOYSTICK_SIDES_LEFT.equals(sides)
                : ShooterModeConfig.JOYSTICK_SIDES_RIGHT.equals(sides);
    }

    static RectF clamp(RectF rect, int width, int height) {
        if (width <= 0 || height <= 0 || rect == null) return new RectF();
        float minW = Math.max(1f, width * ShooterModeConfig.MIN_JOYSTICK_RECT_FRACTION);
        float minH = Math.max(1f, height * ShooterModeConfig.MIN_JOYSTICK_RECT_FRACTION);
        float w = Math.max(minW, Math.min(rect.right - rect.left, width));
        float h = Math.max(minH, Math.min(rect.bottom - rect.top, height));
        float left = Math.max(0f, Math.min(rect.left, width - w));
        float top = Math.max(0f, Math.min(rect.top, height - h));
        rect.left = left;
        rect.top = top;
        rect.right = left + w;
        rect.bottom = top + h;
        return rect;
    }

    private static float clampRadius(float radiusFraction) {
        return Math.max(
                ShooterModeConfig.MIN_LANDSCAPE_CORNER_RADIUS,
                Math.min(radiusFraction, ShooterModeConfig.MAX_LANDSCAPE_CORNER_RADIUS)
        );
    }
}
