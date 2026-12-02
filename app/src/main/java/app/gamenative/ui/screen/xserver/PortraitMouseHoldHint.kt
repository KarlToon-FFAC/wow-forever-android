package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import app.gamenative.R
import com.winlator.xserver.Pointer
import kotlin.math.roundToInt

internal class PortraitMouseHoldHint(context: Context) : TextView(context) {
    private var upper = 0
    private var lower = 0

    init {
        val density = resources.displayMetrics.density
        val horizontalPadding = (12 * density).roundToInt()
        val verticalPadding = (5 * density).roundToInt()
        setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        background = GradientDrawable().apply {
            cornerRadius = 16 * density
            setColor(Color.argb(215, 32, 37, 46))
        }
        setTextColor(Color.WHITE)
        textSize = 12f
        gravity = Gravity.CENTER
        visibility = GONE
    }

    fun updateUpper(button: Pointer.Button?, pressed: Boolean) {
        upper = message(button, pressed)
        render()
    }

    fun updateLower(button: Pointer.Button?, pressed: Boolean) {
        lower = message(button, pressed)
        render()
    }

    private fun message(button: Pointer.Button?, pressed: Boolean) = when (button) {
        Pointer.Button.BUTTON_LEFT -> if (pressed) R.string.portrait_mouse_left_held else R.string.portrait_mouse_left_ready
        Pointer.Button.BUTTON_RIGHT -> if (pressed) R.string.portrait_mouse_right_held else R.string.portrait_mouse_right_ready
        else -> 0
    }

    private fun render() {
        val messages = listOf(upper, lower).filter { it != 0 }.distinct()
        text = messages.joinToString("\n") { resources.getString(it) }
        visibility = if (messages.isEmpty()) GONE else VISIBLE
    }
}
