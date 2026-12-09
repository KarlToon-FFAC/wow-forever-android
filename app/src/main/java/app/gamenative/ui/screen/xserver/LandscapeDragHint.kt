package app.gamenative.ui.screen.xserver

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Left-edge pill shown while a landscape long-press drag is active. */
internal class LandscapeDragHint(context: Context) : TextView(context) {
    init {
        val density = resources.displayMetrics.density
        val horizontalPadding = (10 * density).roundToInt()
        val verticalPadding = (6 * density).roundToInt()
        setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
        background = GradientDrawable().apply {
            cornerRadius = 14 * density
            setColor(Color.argb(215, 32, 37, 46))
        }
        setTextColor(Color.WHITE)
        textSize = 13f
        gravity = Gravity.CENTER
        text = "拖动中"
        visibility = GONE
    }

    fun setDragging(dragging: Boolean) {
        visibility = if (dragging) VISIBLE else GONE
    }

    fun attachTo(host: FrameLayout) {
        if (parent === host) return
        (parent as? FrameLayout)?.removeView(this)
        val density = resources.displayMetrics.density
        host.addView(this, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_VERTICAL or Gravity.START,
        ).apply {
            marginStart = (10 * density).roundToInt()
        })
    }
}
