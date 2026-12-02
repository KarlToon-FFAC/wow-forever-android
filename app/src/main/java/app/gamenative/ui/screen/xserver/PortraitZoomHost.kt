package app.gamenative.ui.screen.xserver

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import app.gamenative.R
import kotlin.math.abs
import kotlin.math.roundToInt
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.hypot

/** The rendered surface and its input sibling share one transform. Android maps child touch coordinates back into game space. */
internal class PortraitZoomHost(context: Context, val widePan: Boolean = false, private val zoomEnabled: Boolean = true) : FrameLayout(context) {
    val content = FrameLayout(context).apply { pivotX = 0f; pivotY = 0f }
    var onWheel: ((Float, Float, Int) -> Unit)? = null
    var useThreeFingerWheel: () -> Boolean = { true }
    private val wheelStep = 14f * resources.displayMetrics.density
    private var threeY = Float.NaN
    private var threeX = 0f
    private var wheelCaptured = false
    private var wheelAnchorY = 0f
    private var captured = false
    private var lastSpan = 0f
    private var lastFocusX = 0f
    private var lastFocusY = 0f

    private val resetButton = Button(context).apply {
        setText(R.string.portrait_restore_screen)
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.WHITE)
        backgroundTintList = ColorStateList.valueOf(Color.argb(215, 32, 37, 46))
        visibility = GONE
        setOnClickListener { resetViewport(width = this@PortraitZoomHost.width) }
    }

    init { addView(content) }

    fun attachFloatingControls(controlsPanel: FrameLayout): LinearLayout {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val params = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        params.topMargin = (4 * resources.displayMetrics.density).roundToInt()
        controlsPanel.addView(column, params)
        if (zoomEnabled) column.addView(resetButton,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        return column
    }

    private fun initialX(width: Int) = if (widePan) (width - content.measuredWidth) * .5f else 0f

    private fun resetViewport(width: Int) {
        content.scaleX = 1f
        content.scaleY = 1f
        content.translationX = initialX(width)
        content.translationY = 0f
        lastSpan = 0f
        resetButton.visibility = GONE
    }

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
            wheelCaptured = false
            threeY = Float.NaN
            lastSpan = 0f
        }
        if (event.pointerCount == 3 && onWheel != null && useThreeFingerWheel() &&
            (0..2).all { event.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }) {
            val x = (event.getX(0) + event.getX(1) + event.getX(2)) / 3f
            val y = (event.getY(0) + event.getY(1) + event.getY(2)) / 3f
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                threeX = x
                threeY = y
                wheelAnchorY = y
            } else if (action == MotionEvent.ACTION_MOVE && !threeY.isNaN()) {
                val dy = y - threeY
                if (!wheelCaptured && abs(dy) >= wheelStep && abs(dy) > abs(x - threeX)) {
                    if (!captured) {
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                    }
                    wheelCaptured = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (wheelCaptured) {
                    val ticks = ((threeY - y) / wheelStep).toInt()
                    if (ticks != 0) {
                        threeY -= ticks * wheelStep
                        onWheel?.invoke((threeX - content.translationX) / content.scaleX,
                            (wheelAnchorY - content.translationY) / content.scaleY, ticks)
                    }
                }
            }
        }
        if (wheelCaptured) {
            if (action == MotionEvent.ACTION_POINTER_UP || event.pointerCount != 3) threeY = Float.NaN
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                wheelCaptured = false
                captured = false
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            return true
        }
        if (!zoomEnabled) return super.dispatchTouchEvent(event)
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
        val changed = abs(scale - 1f) > .001f || abs(content.translationX - initialX(width)) > .5f ||
            abs(content.translationY) > .5f
        resetButton.visibility = if (changed) VISIBLE else GONE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetViewport(w)
    }
}
