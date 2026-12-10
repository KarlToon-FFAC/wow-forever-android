package app.gamenative.ui.screen.xserver

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import android.widget.Button
import app.gamenative.R
import kotlin.math.abs
import kotlin.math.roundToInt
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.hypot

/** The rendered surface and its input sibling share one transform. Android maps child touch coordinates back into game space. */
internal class PortraitZoomHost(context: Context, val widePan: Boolean = false, private var zoomEnabled: Boolean = true) : FrameLayout(context) {
    fun setZoomEnabled(enabled: Boolean) {
        zoomEnabled = enabled
        if (!enabled) resetViewport(width = width)
    }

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

    // Edge auto-pan: while zoomed in, a finger that has been dragged into an edge band keeps scrolling the viewport that way.
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val startX = FloatArray(MAX_POINTER_ID)
    private val startY = FloatArray(MAX_POINTER_ID)
    private val armed = BooleanArray(MAX_POINTER_ID)
    private var edgeX = 0f
    private var edgeY = 0f
    private var edgeRunning = false
    private var edgeLastMs = 0L
    private val edgeTick = object : Runnable {
        override fun run() {
            if (!edgeRunning) return
            val now = AnimationUtils.currentAnimationTimeMillis()
            val dt = ((now - edgeLastMs) / 1000f).coerceIn(0f, MAX_FRAME_SECONDS)
            edgeLastMs = now
            autoPanStep(dt)
            if (edgeRunning) postOnAnimation(this)
        }
    }
    internal val isEdgePanning get() = edgeRunning
    /** Current edge pressure per axis in -1..1 (positive X = finger at the left edge, viewport moves left). */
    internal val edgePressure get() = edgeX to edgeY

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

    private var floatingColumn: LinearLayout? = null

    /**
     * Places the 「还原屏幕」 column (and callers may add more) on [controlsPanel].
     * [topInsetPx] is the Y of the controls band in [controlsPanel] coordinates — needed when the
     * panel is a full-screen pass-through overlay above [InputControlsView] (see XServerScreen).
     */
    fun attachFloatingControls(controlsPanel: FrameLayout, topInsetPx: Int = 0): LinearLayout {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        floatingColumn = column
        val params = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        params.topMargin = floatingTopMargin(topInsetPx)
        controlsPanel.addView(column, params)
        if (zoomEnabled) column.addView(resetButton,
            LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        return column
    }

    /** Keep the restore column at the top of the controls band when the host height changes. */
    fun setFloatingControlsTopInset(topInsetPx: Int) {
        val column = floatingColumn ?: return
        val params = column.layoutParams as? LayoutParams ?: return
        val margin = floatingTopMargin(topInsetPx)
        if (params.topMargin == margin) return
        params.topMargin = margin
        column.layoutParams = params
    }

    private fun floatingTopMargin(topInsetPx: Int) =
        topInsetPx.coerceAtLeast(0) + (4 * resources.displayMetrics.density).roundToInt()

    private fun initialX(width: Int) = if (widePan) (width - content.measuredWidth) * .5f else 0f

    private fun resetViewport(width: Int) {
        content.scaleX = 1f
        content.scaleY = 1f
        content.translationX = initialX(width)
        content.translationY = 0f
        lastSpan = 0f
        stopEdgePan()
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
        try {
            return dispatchZoomTouch(event)
        } finally {
            trackEdgePan(event)
        }
    }

    private fun dispatchZoomTouch(event: MotionEvent): Boolean {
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
        content.translationX = clampX(x - (oldX - content.translationX) * factor, scale)
        content.translationY = clampY(y - (oldY - content.translationY) * factor, scale)
        content.scaleX = scale
        content.scaleY = scale
        updateResetVisibility()
        if (scale <= 1f) stopEdgePan()
    }

    private fun clampX(tx: Float, scale: Float) = tx.coerceIn(minOf(0f, width - content.width * scale), 0f)
    private fun clampY(ty: Float, scale: Float) = ty.coerceIn(minOf(0f, height - content.height * scale), 0f)

    private fun updateResetVisibility() {
        val changed = abs(content.scaleX - 1f) > .001f || abs(content.translationX - initialX(width)) > .5f ||
            abs(content.translationY) > .5f
        resetButton.visibility = if (changed) VISIBLE else GONE
    }

    private val edgeActive get() = zoomEnabled && content.scaleX > 1f + .001f && width > 0 && height > 0

    private fun bandFor(size: Int) = minOf((size * EDGE_FRACTION).coerceIn(EDGE_MIN_DP * density, EDGE_MAX_DP * density), size / 2f)

    /** 0 outside the band, ramping to 1 at the border; positive = near the low edge (left/top). */
    private fun edgeFactor(p: Float, size: Int): Float {
        val band = bandFor(size)
        return when {
            p < band -> ((band - p) / band).coerceAtMost(1f)
            p > size - band -> -((p - (size - band)) / band).coerceAtMost(1f)
            else -> 0f
        }
    }

    private fun trackEdgePan(event: MotionEvent) {
        val action = event.actionMasked
        when (action) {
            MotionEvent.ACTION_DOWN -> armed.fill(false)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { armed.fill(false); stopEdgePan(); return }
        }
        val liftedIndex = if (action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        for (i in 0 until event.pointerCount) {
            val id = event.getPointerId(i)
            if (id !in 0 until MAX_POINTER_ID) continue
            if (action == MotionEvent.ACTION_DOWN || (action == MotionEvent.ACTION_POINTER_DOWN && i == event.actionIndex)) {
                startX[id] = event.getX(i); startY[id] = event.getY(i); armed[id] = false
            } else if (!armed[id] && hypot(event.getX(i) - startX[id], event.getY(i) - startY[id]) > touchSlop) {
                armed[id] = true
            }
        }
        if (liftedIndex >= 0) event.getPointerId(liftedIndex).let { if (it in 0 until MAX_POINTER_ID) armed[it] = false }
        if (!edgeActive || action == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount > 2) { stopEdgePan(); return }
        val remaining = (0 until event.pointerCount).filter { it != liftedIndex }
        var px = Float.NaN
        var py = Float.NaN
        if (remaining.size == 1) {
            val i = remaining[0]
            val id = event.getPointerId(i)
            if (id in 0 until MAX_POINTER_ID && armed[id]) { px = event.getX(i); py = event.getY(i) }
        } else if (remaining.size == 2 && captured) {
            val anyArmed = remaining.any { val id = event.getPointerId(it); id in 0 until MAX_POINTER_ID && armed[id] }
            if (anyArmed) {
                px = (event.getX(remaining[0]) + event.getX(remaining[1])) * .5f
                py = (event.getY(remaining[0]) + event.getY(remaining[1])) * .5f
            }
        }
        if (px.isNaN()) { stopEdgePan(); return }
        edgeX = edgeFactor(px, width)
        edgeY = edgeFactor(py, height)
        if (edgeX == 0f && edgeY == 0f) stopEdgePan() else startEdgePan()
    }

    private fun startEdgePan() {
        if (edgeRunning) return
        edgeRunning = true
        edgeLastMs = AnimationUtils.currentAnimationTimeMillis()
        postOnAnimation(edgeTick)
    }

    internal fun stopEdgePan() {
        edgeRunning = false
        edgeX = 0f
        edgeY = 0f
        removeCallbacks(edgeTick)
    }

    /** Advances the viewport by one frame of edge auto-pan. Returns true if the viewport actually moved. */
    internal fun autoPanStep(dtSeconds: Float): Boolean {
        if (!edgeRunning) return false
        if (!edgeActive || (edgeX == 0f && edgeY == 0f)) { stopEdgePan(); return false }
        val scale = content.scaleX
        val maxStep = EDGE_MAX_SPEED_DP_PER_S * density * dtSeconds
        val tx = clampX(content.translationX + edgeX * maxStep, scale)
        val ty = clampY(content.translationY + edgeY * maxStep, scale)
        val moved = tx != content.translationX || ty != content.translationY
        content.translationX = tx
        content.translationY = ty
        updateResetVisibility()
        return moved
    }

    override fun onDetachedFromWindow() {
        stopEdgePan()
        armed.fill(false)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetViewport(w)
    }

    companion object {
        /** Edge band = 10% of the host side, kept within 28..40 dp. */
        internal const val EDGE_FRACTION = 0.10f
        internal const val EDGE_MIN_DP = 28f
        internal const val EDGE_MAX_DP = 40f
        /** Pan speed scales linearly 0 -> this value from the inner band border to the screen edge. */
        internal const val EDGE_MAX_SPEED_DP_PER_S = 480f
        private const val MAX_FRAME_SECONDS = 0.05f
        private const val MAX_POINTER_ID = 32
    }
}
