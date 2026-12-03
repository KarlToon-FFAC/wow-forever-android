package app.gamenative.data

import org.json.JSONArray
import org.json.JSONObject

enum class QuadrantDrag { POINTER, LEFT_DRAG, RIGHT_DRAG, MOVEMENT_STICK, RIGHT_STICK, HOLD_KEY, NONE }

enum class QuadrantMouseHold { NONE, LEFT, RIGHT }

/**
 * How the quadrant's single tap binding fires. A quadrant owns exactly one tap binding, so single
 * and double tap are mutually exclusive by construction: choosing one replaces the other.
 */
enum class QuadrantTapTrigger { SINGLE, DOUBLE }

data class ShooterQuadrant(val tap: String, val drag: QuadrantDrag, val held: String = "NONE",
                          val mouseHold: QuadrantMouseHold = QuadrantMouseHold.NONE,
                          val tapTrigger: QuadrantTapTrigger = QuadrantTapTrigger.SINGLE,
                          val sensitivity: Float = DEFAULT_SENSITIVITY) {
    /** Effective trigger, or null when no tap action is bound. */
    val activeTapTrigger: QuadrantTapTrigger? get() = if (tap == "NONE") null else tapTrigger
    val singleTapBinding: String get() = if (tapTrigger == QuadrantTapTrigger.SINGLE) tap else "NONE"
    val doubleTapBinding: String get() = if (tapTrigger == QuadrantTapTrigger.DOUBLE) tap else "NONE"

    /** Pointer-style drags move the cursor and honor [sensitivity]. */
    val usesTouchpadSensitivity: Boolean
        get() = drag == QuadrantDrag.POINTER || drag == QuadrantDrag.LEFT_DRAG || drag == QuadrantDrag.RIGHT_DRAG

    fun withSingleTap(binding: String) = copy(tap = binding, tapTrigger = QuadrantTapTrigger.SINGLE)
    fun withDoubleTap(binding: String) = copy(tap = binding, tapTrigger = QuadrantTapTrigger.DOUBLE)

    companion object {
        const val DEFAULT_SENSITIVITY = 1f
        const val MIN_SENSITIVITY = 0.2f
        const val MAX_SENSITIVITY = 3f

        fun normalizeSensitivity(value: Float): Float =
            if (value.isFinite()) value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY) else DEFAULT_SENSITIVITY

        // Coordinate-system order: upper right, upper left, lower left, lower right.
        val defaults = listOf(
            ShooterQuadrant("MOUSE_RIGHT_BUTTON", QuadrantDrag.POINTER, mouseHold = QuadrantMouseHold.RIGHT),
            ShooterQuadrant("MOUSE_LEFT_BUTTON", QuadrantDrag.POINTER, mouseHold = QuadrantMouseHold.LEFT),
            ShooterQuadrant("NONE", QuadrantDrag.MOVEMENT_STICK),
            ShooterQuadrant("NONE", QuadrantDrag.RIGHT_STICK),
        )

        val mouseButtons = setOf("MOUSE_LEFT_BUTTON", "MOUSE_RIGHT_BUTTON", "MOUSE_MIDDLE_BUTTON")
        fun read(array: JSONArray?) = defaults.mapIndexed { index, default ->
            val item = array?.optJSONObject(index) ?: return@mapIndexed default
            fun binding(key: String, fallback: String): String {
                val name = item.optString(key, fallback)
                return name.takeIf { it == "NONE" || it in mouseButtons || it in ShooterModeConfig.SPRINT_BINDINGS } ?: fallback
            }
            val tap = binding("tap", default.tap)
            val mouseHold = QuadrantMouseHold.entries.firstOrNull { it.name == item.optString("mouseHold") } ?: when {
                item.optBoolean("holdToLeftDrag") -> QuadrantMouseHold.LEFT
                index == 0 && tap == "MOUSE_RIGHT_BUTTON" -> QuadrantMouseHold.RIGHT
                item.has("holdToLeftDrag") || index == 0 -> QuadrantMouseHold.NONE
                else -> default.mouseHold
            }
            ShooterQuadrant(tap,
                QuadrantDrag.values().firstOrNull { it.name == item.optString("drag") } ?: default.drag,
                binding("held", default.held), mouseHold,
                // Older configs only knew single tap.
                QuadrantTapTrigger.entries.firstOrNull { it.name == item.optString("tapTrigger") } ?: QuadrantTapTrigger.SINGLE,
                normalizeSensitivity(item.optDouble("sensitivity", DEFAULT_SENSITIVITY.toDouble()).toFloat()))
        }

        fun write(values: List<ShooterQuadrant>) = JSONArray().apply {
            values.forEach { put(JSONObject().put("tap", it.tap).put("drag", it.drag.name).put("held", it.held).put("mouseHold", it.mouseHold.name)
                .put("tapTrigger", it.tapTrigger.name).put("sensitivity", normalizeSensitivity(it.sensitivity).toDouble())) }
        }
    }
}
