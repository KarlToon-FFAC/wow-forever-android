package app.gamenative.data

import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min

/**
 * Axis-aligned landscape shooter joystick recognition zone, stored as fractions of the view
 * (0..1) so it survives resolution changes.
 */
data class LandscapeJoystickRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    fun isValid(): Boolean = right > left && bottom > top

    fun toJson(): JSONObject = JSONObject().apply {
        put(KEY_LEFT, left.toDouble())
        put(KEY_TOP, top.toDouble())
        put(KEY_RIGHT, right.toDouble())
        put(KEY_BOTTOM, bottom.toDouble())
    }

    companion object {
        private const val KEY_LEFT = "left"
        private const val KEY_TOP = "top"
        private const val KEY_RIGHT = "right"
        private const val KEY_BOTTOM = "bottom"

        @JvmStatic
        fun fromJson(obj: JSONObject?): LandscapeJoystickRect? {
            if (obj == null) return null
            val rect = LandscapeJoystickRect(
                left = obj.optDouble(KEY_LEFT, Double.NaN).toFloat(),
                top = obj.optDouble(KEY_TOP, Double.NaN).toFloat(),
                right = obj.optDouble(KEY_RIGHT, Double.NaN).toFloat(),
                bottom = obj.optDouble(KEY_BOTTOM, Double.NaN).toFloat(),
            )
            if (!rect.left.isFinite() || !rect.top.isFinite() ||
                !rect.right.isFinite() || !rect.bottom.isFinite()
            ) {
                return null
            }
            return clamp(rect)
        }

        @JvmStatic
        fun clamp(rect: LandscapeJoystickRect): LandscapeJoystickRect {
            val minSize = ShooterModeConfig.MIN_JOYSTICK_RECT_FRACTION
            var left = rect.left.coerceIn(0f, 1f)
            var top = rect.top.coerceIn(0f, 1f)
            var right = rect.right.coerceIn(0f, 1f)
            var bottom = rect.bottom.coerceIn(0f, 1f)
            if (right - left < minSize) {
                right = min(1f, left + minSize)
                left = max(0f, right - minSize)
            }
            if (bottom - top < minSize) {
                bottom = min(1f, top + minSize)
                top = max(0f, bottom - minSize)
            }
            return LandscapeJoystickRect(left, top, right, bottom)
        }
    }
}
