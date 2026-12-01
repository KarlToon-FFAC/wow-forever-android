package app.gamenative.data

import org.json.JSONArray
import org.json.JSONObject

enum class QuadrantDrag { POINTER, LEFT_DRAG, RIGHT_DRAG, MOVEMENT_STICK, RIGHT_STICK, HOLD_KEY, NONE }

enum class QuadrantMouseHold { NONE, LEFT, RIGHT }

data class ShooterQuadrant(val tap: String, val drag: QuadrantDrag, val held: String = "NONE",
                          val mouseHold: QuadrantMouseHold = QuadrantMouseHold.NONE) {
    companion object {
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
                binding("held", default.held), mouseHold)
        }

        fun write(values: List<ShooterQuadrant>) = JSONArray().apply {
            values.forEach { put(JSONObject().put("tap", it.tap).put("drag", it.drag.name).put("held", it.held).put("mouseHold", it.mouseHold.name)) }
        }
    }
}
