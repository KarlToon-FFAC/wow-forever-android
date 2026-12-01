package app.gamenative.data

import org.json.JSONArray
import org.json.JSONObject

enum class QuadrantDrag { POINTER, LEFT_DRAG, RIGHT_DRAG, MOVEMENT_STICK, RIGHT_STICK, HOLD_KEY, NONE }

data class ShooterQuadrant(val tap: String, val drag: QuadrantDrag, val held: String = "NONE",
                          val holdToLeftDrag: Boolean = false) {
    companion object {
        // Coordinate-system order: upper right, upper left, lower left, lower right.
        val defaults = listOf(
            ShooterQuadrant("MOUSE_RIGHT_BUTTON", QuadrantDrag.POINTER),
            ShooterQuadrant("MOUSE_LEFT_BUTTON", QuadrantDrag.POINTER, holdToLeftDrag = true),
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
            ShooterQuadrant(binding("tap", default.tap),
                QuadrantDrag.values().firstOrNull { it.name == item.optString("drag") } ?: default.drag,
                binding("held", default.held), item.optBoolean("holdToLeftDrag", default.holdToLeftDrag))
        }

        fun write(values: List<ShooterQuadrant>) = JSONArray().apply {
            values.forEach { put(JSONObject().put("tap", it.tap).put("drag", it.drag.name).put("held", it.held).put("holdToLeftDrag", it.holdToLeftDrag)) }
        }
    }
}
