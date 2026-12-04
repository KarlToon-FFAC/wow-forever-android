package app.gamenative.ui.screen.xserver

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.winlator.renderer.VulkanRenderer
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Where X screen pixel (x, y) appears on the renderer surface, matching VulkanRenderer.updateTransform:
 * fit (letterboxed, aspect kept), fill (cropped, aspect kept) or stretch / fullscreen.
 */
internal data class SurfaceMapping(val scaleX: Float, val scaleY: Float, val offsetX: Float, val offsetY: Float) {
    fun mapX(x: Float): Float = x * scaleX + offsetX
    fun mapY(y: Float): Float = y * scaleY + offsetY
    fun map(x: Float, y: Float): PointF = PointF(mapX(x), mapY(y))

    companion object {
        fun of(scalingMode: Int, fullscreen: Boolean, surfaceWidth: Int, surfaceHeight: Int, screenWidth: Int, screenHeight: Int): SurfaceMapping? {
            if (surfaceWidth <= 0 || surfaceHeight <= 0 || screenWidth <= 0 || screenHeight <= 0) return null
            val sw = surfaceWidth.toFloat(); val sh = surfaceHeight.toFloat()
            val w = screenWidth.toFloat(); val h = screenHeight.toFloat()
            return when {
                fullscreen || scalingMode == VulkanRenderer.SCALE_STRETCH -> SurfaceMapping(sw / w, sh / h, 0f, 0f)
                scalingMode == VulkanRenderer.SCALE_FILL -> {
                    val scale = max(sw / w, sh / h)
                    val dstW = (w * scale).roundToInt(); val dstH = (h * scale).roundToInt()
                    SurfaceMapping(dstW / w, dstH / h, ((sw - dstW) * .5f).roundToInt().toFloat(), ((sh - dstH) * .5f).roundToInt().toFloat())
                }
                else -> {
                    // ViewTransformation: aspect = min ratio, offset = (int) half the spare room.
                    val aspect = min(sw / w, sh / h)
                    SurfaceMapping(aspect, aspect, ((sw - w * aspect) * .5f).toInt().toFloat(), ((sh - h * aspect) * .5f).toInt().toFloat())
                }
            }
        }
    }
}

/**
 * Highlight over the nameplate of the enemy the finger rests on in an enemy menu: a pulsing magenta
 * ring with a white rim around the plate's marker, and a "#n" tag with a pointer above it. It sits above
 * the radial menu overlay (so a plate under the menu is still marked) and never takes touches.
 * Magenta and white keep it apart from the four threat colours, the gold target ring and the sky-blue
 * "attacking" glow. Its size is fixed on screen, whatever the unit's distance, and kept compact so it marks the plate without covering nearby units.
 */
@SuppressLint("ViewConstructor")
internal class NameplateHighlightView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    /** Centre of the marked plate in this view's coordinates, null when nothing is marked. */
    var point: PointF? = null
        private set
    var number = 0
        private set
    private var shownAt = 0L

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = MAGENTA }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x99000000.toInt() }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = MAGENTA }
    private val tagFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = MAGENTA }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); textAlign = Paint.Align.CENTER; isFakeBoldText = true; textSize = 10f * density
    }
    private val arrow = Path()

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = GONE
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?): Boolean = false

    /** Marks [number] at [at] (view coordinates); null hides the highlight. */
    fun show(at: PointF?, number: Int) {
        if (at == null || number <= 0) { hide(); return }
        if (point == null) shownAt = SystemClock.uptimeMillis()
        point = at; this.number = number
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            // The menu overlay brings itself to the front when it opens; the highlight goes above it.
            bringToFront()
        }
        invalidate()
    }

    fun hide() {
        if (point == null && visibility == GONE) return
        point = null; number = 0
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val p = point ?: return
        // A gentle 0.9 s pulse: the ring breathes by a few pixels and its glow fades in and out.
        val phase = ((SystemClock.uptimeMillis() - shownAt) % PULSE_MS) / PULSE_MS.toFloat()
        val wave = (sin(phase * 2 * PI).toFloat() + 1f) * .5f
        val radius = (RING_DP + 2f * wave) * density
        glow.alpha = (40 + 50 * wave).roundToInt()
        canvas.drawCircle(p.x, p.y, radius + 2.5f * density, glow)
        shade.strokeWidth = 4f * density
        canvas.drawCircle(p.x, p.y, radius, shade)
        rim.strokeWidth = 3f * density
        canvas.drawCircle(p.x, p.y, radius, rim)
        ring.strokeWidth = 2f * density
        canvas.drawCircle(p.x, p.y, radius, ring)
        // "#n" tag and a downward pointer above the ring.
        val label = "#$number"
        val tagW = tagText.measureText(label) + 8f * density
        val tagH = 14f * density
        val tagBottom = p.y - radius - 6f * density
        canvas.drawRoundRect(p.x - tagW / 2, tagBottom - tagH, p.x + tagW / 2, tagBottom, tagH / 2, tagH / 2, tagFill)
        arrow.reset()
        arrow.moveTo(p.x - 4f * density, tagBottom - 1f)
        arrow.lineTo(p.x + 4f * density, tagBottom - 1f)
        arrow.lineTo(p.x, tagBottom + 5f * density)
        arrow.close()
        canvas.drawPath(arrow, tagFill)
        canvas.drawText(label, p.x, tagBottom - tagH / 2 - (tagText.ascent() + tagText.descent()) / 2, tagText)
        postInvalidateOnAnimation()
    }

    companion object {
        const val MAGENTA = 0xFFFF2BD6.toInt()
        const val RING_DP = 12f
        const val PULSE_MS = 900L
    }
}

/**
 * Maps a point in [view]'s own coordinates to [ancestor]'s, through every view's scale and translation
 * (the portrait zoom host scales the game view). Null when [view] is not inside [ancestor].
 */
internal fun mapToAncestor(view: View, ancestor: View, x: Float, y: Float): PointF? {
    val pts = floatArrayOf(x, y)
    var v: View = view
    while (v !== ancestor) {
        val m = v.matrix
        if (!m.isIdentity) m.mapPoints(pts)
        pts[0] += v.left; pts[1] += v.top
        val parent = v.parent as? View ?: return null
        pts[0] -= parent.scrollX; pts[1] -= parent.scrollY
        v = parent
    }
    return PointF(pts[0], pts[1])
}
