package app.gamenative.ui.screen.xserver

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot

/**
 * Invisible, real-time hit targets over the numbered badges in front of on-screen nameplates.
 * [targets] are in this view's coordinates and must be updated as the plates move. A short tap
 * inside a target selects that enemy; anything that is not a tap, or a miss, is left to views below
 * (on-screen buttons, the game). Never draws.
 */
@SuppressLint("ViewConstructor")
internal class NameplateNumberHitView(context: Context) : View(context) {
    data class Target(val number: Int, val x: Float, val y: Float)

    var targets: List<Target> = emptyList()
    var hitsEnabled = true
    var onSelect: ((Int) -> Unit)? = null

    private val radius = HIT_RADIUS_DP * resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var downNumber = 0
    private var dragged = false

    init {
        isClickable = true
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        setWillNotDraw(true)
    }

    /** The nearest number whose target contains ([x], [y]), or 0 when none. */
    fun hitNumber(x: Float, y: Float): Int {
        if (!hitsEnabled) return 0
        var best = 0
        var bestD = radius
        for (t in targets) {
            if (t.number <= 0) continue
            val d = hypot(x - t.x, y - t.y)
            if (d <= bestD) {
                bestD = d
                best = t.number
            }
        }
        return best
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val number = hitNumber(event.x, event.y)
                if (number <= 0) return false
                pointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                downNumber = number
                dragged = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId == MotionEvent.INVALID_POINTER_ID) return false
                val i = event.findPointerIndex(pointerId)
                if (i < 0) return true
                if (hypot(event.getX(i) - downX, event.getY(i) - downY) > touchSlop) dragged = true
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = event.actionIndex
                if (event.getPointerId(i) != pointerId) return pointerId != MotionEvent.INVALID_POINTER_ID
                val number = downNumber
                // A short press that started on the number still selects if the finger stays
                // inside touch slop, even when UP is a few pixels outside the 22dp circle.
                val tap = !dragged && number > 0
                pointerId = MotionEvent.INVALID_POINTER_ID
                downNumber = 0
                if (tap) onSelect?.invoke(number)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pointerId = MotionEvent.INVALID_POINTER_ID
                downNumber = 0
                dragged = false
                return true
            }
        }
        return pointerId != MotionEvent.INVALID_POINTER_ID
    }

    companion object {
        /** Finger-sized target around the 34-unit badge, still smaller than a typical nameplate bar. */
        const val HIT_RADIUS_DP = 22f
    }
}
