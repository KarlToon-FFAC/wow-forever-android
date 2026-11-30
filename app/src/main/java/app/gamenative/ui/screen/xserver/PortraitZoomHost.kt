package app.gamenative.ui.screen.xserver

import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import kotlin.math.hypot

/** The rendered surface and its input sibling share one transform. Android maps child touch coordinates back into game space. */
internal class PortraitZoomHost(context: Context, val widePan: Boolean = false) : FrameLayout(context) {
    val content = FrameLayout(context).apply { pivotX = 0f; pivotY = 0f }
    private var captured = false
    private var lastSpan = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    init { addView(content) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (widePan) {
            val w = maxOf(measuredWidth, (measuredHeight * 16 + 8) / 9)
            val h = (w * 9 + 8) / 16
            content.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY))
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            captured = false
            lastSpan = 0f
        }
        if (!captured && action == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == 2 &&
            event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER && event.getToolType(1) == MotionEvent.TOOL_TYPE_FINGER) {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            captured = true
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (!captured) return super.dispatchTouchEvent(event)
        if (event.pointerCount == 2 && (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_DOWN)) {
            val x = (event.getX(0) + event.getX(1)) * .5f
            val y = (event.getY(0) + event.getY(1)) * .5f
            val span = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
            if (lastSpan > 0f && action == MotionEvent.ACTION_MOVE && span > 0f) {
                transform(lastFocusX, lastFocusY, x, y, span / lastSpan)
            }
            lastFocusX = x
            lastFocusY = y
            lastSpan = span
        } else lastSpan = 0f
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            captured = false
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    internal fun transform(oldX: Float, oldY: Float, x: Float, y: Float, ratio: Float) {
        val minScale = if (widePan && content.width > 0) (width.toFloat() / content.width).coerceAtMost(1f) else 1f
        val scale = (content.scaleX * ratio).coerceIn(minScale, 4f)
        val factor = scale / content.scaleX
        content.translationX = (x - (oldX - content.translationX) * factor).coerceIn(minOf(0f, width - content.width * scale), 0f)
        content.translationY = (y - (oldY - content.translationY) * factor).coerceIn(minOf(0f, height - content.height * scale), 0f)
        content.scaleX = scale
        content.scaleY = scale
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        content.scaleX = 1f
        content.scaleY = 1f
        content.translationX = if (widePan) (w - content.measuredWidth) * .5f else 0f
        content.translationY = 0f
        lastSpan = 0f
    }
}
