package app.gamenative.actionbar

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import app.gamenative.R
import app.gamenative.input.WowButtonIcons
import app.gamenative.utils.Net
import okhttp3.Request
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.math.ceil

internal object ActionTextures {
    private val workers = Executors.newFixedThreadPool(2)
    private val images = LruCache<Int, Bitmap>(128)
    private val waiting = mutableSetOf<Int>()
    private val retryAt = LruCache<Int, Long>(256)
    private var names: Map<Int, String>? = null
    private var tiles: Map<String, String>? = null
    private val client by lazy { Net.http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build() }

    private val indexLock = Any()
    internal fun resolve(context: Context, id: Int): Pair<String?, String?> = synchronized(indexLock) {
        val byId = names ?: GZIPInputStream(context.assets.open("actionbar/icon-names.bin")).bufferedReader().useLines { lines ->
            lines.associate { line -> line.substringBefore('\t').toInt() to line.substringAfter('\t') }
        }.also { names = it }
        val name = byId[id] ?: return@synchronized null to null
        val byTexture = tiles ?: WowButtonIcons.entries(context).values.associate { it.texture to it.key }.also { tiles = it }
        name to byTexture[name]
    }

    @Synchronized fun get(context: Context, id: Int): Bitmap? {
        if (id <= 0) return null
        images.get(id)?.let { return it }
        if ((retryAt.get(id) ?: 0L) > SystemClock.uptimeMillis() || !waiting.add(id)) return null
        val app = context.applicationContext
        workers.execute {
            val bitmap = runCatching { load(app, id) }.getOrNull()
            synchronized(this) {
                waiting.remove(id)
                if (bitmap != null) images.put(id, bitmap) else retryAt.put(id, SystemClock.uptimeMillis() + 60_000)
            }
        }
        return null
    }

    private fun load(context: Context, id: Int): Bitmap? {
        val (name, tile) = resolve(context, id)
        if (tile != null) WowButtonIcons.bitmap(context, tile)?.let { return it }
        val dir = File(context.cacheDir, "actionbar-icons").apply { mkdirs() }
        val file = File(dir, "$id.jpg")
        if (file.isFile) BitmapFactory.decodeFile(file.path)?.let { return it }
        val urls = buildList {
            if (name != null) add("https://wow.zamimg.com/images/wow/icons/large/$name.jpg")
            add("https://render.worldofwarcraft.com/us/icons/56/$id.jpg")
        }
        for (url in urls) {
            val bytes = runCatching { client.newCall(Request.Builder().url(url).build()).execute().use {
                if (it.isSuccessful) it.body?.byteStream()?.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val chunk = ByteArray(4096)
                    while (out.size() <= 128 * 1024) {
                        val read = input.read(chunk); if (read < 0) break
                        out.write(chunk, 0, read)
                    }
                    out.toByteArray().takeIf { b -> b.size <= 128 * 1024 }
                } else null
            } }.getOrNull() ?: continue
            val image = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            runCatching { file.writeBytes(bytes) }
            return image
        }
        return null
    }
}

/** Draw on the UI thread. A clockwise reveal uncovers the original, full-colour icon. */
object ActionBarFace {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val nextRefresh = java.util.WeakHashMap<View, Long>()
    private val square = RectF()
    private val circle = RectF()
    private val inset = RectF()
    private var normalFrame: Bitmap? = null
    private var emptySlot: Bitmap? = null
    @JvmStatic @JvmOverloads fun draw(
        view: View,
        canvas: Canvas,
        slot: Int,
        x: Float,
        y: Float,
        side: Float,
        alpha: Int,
        pressed: Boolean,
        cornerLabel: String? = null,
        labelScale: Float = 1f,
    ) {
        if (side < 2 || alpha <= 0) return
        val reading = ActionBarSync.reading(slot)
        val icon = reading?.let { ActionTextures.get(view.context, it.icon) }
        val half = side / 2
        square.set(x-half, y-half, x+half, y+half)
        if (normalFrame == null) normalFrame = BitmapFactory.decodeResource(view.resources, R.drawable.wow_actionbar_frame)
        if (emptySlot == null) emptySlot = BitmapFactory.decodeResource(view.resources, R.drawable.wow_actionbar_empty)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.alpha = alpha
        // Forever's ActionButtonTemplate insets the swipe by 3 units on a 45-unit button.
        inset.set(square)
        inset.inset(side * 3f / 45f, side * 3f / 45f)
        val texture = icon ?: emptySlot
        if (texture != null) canvas.drawBitmap(texture, null, inset, paint)
        if (icon != null && reading != null && (reading.flags and 3) != 0) {
            paint.color = if (reading.flags and 2 != 0) Color.RED else Color.rgb(35, 80, 220)
            paint.alpha = (alpha * .38f).toInt()
            canvas.drawRect(inset, paint)
        }
        if (pressed) {
            paint.color = Color.BLACK
            paint.alpha = alpha / 4
            canvas.drawRect(inset, paint)
        }
        if (icon == null && (reading == null || reading.icon != 0)) {
            drawNumber(canvas, if (slot > 96) "姿·${slot - 96}" else "${(slot-1)/12+1}·${(slot-1)%12+1}", x, y, side*.32f, alpha)
        }
        if (reading != null) drawCooldown(canvas, inset, reading, alpha)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.alpha = alpha
        normalFrame?.let { canvas.drawBitmap(it, null, square, paint) }
        if (reading != null && reading.flags and 4 != 0) {
            paint.style = Paint.Style.STROKE
            paint.color = Color.rgb(255, 202, 70)
            paint.alpha = alpha
            paint.strokeWidth = maxOf(2f, side * .035f)
            canvas.drawRect(inset, paint)
            paint.style = Paint.Style.FILL
        }
        val hasCornerLabel = !cornerLabel.isNullOrBlank()
        // WoW-style item stack / usable quantity in the lower-right corner (moves to upper-right when a user corner label is shown).
        if (reading != null && reading.count > 0) drawCornerCount(canvas, inset, reading.count, alpha, topRight = hasCornerLabel)
        if (hasCornerLabel) drawCornerLabel(canvas, inset, cornerLabel!!, labelScale, alpha)
        val delay = if (reading != null && reading.remaining > 0f) 40L else 160L
        val now = SystemClock.uptimeMillis()
        val pending = nextRefresh[view] ?: 0
        if (pending <= now || now + delay < pending) {
            nextRefresh[view] = now + delay
            view.postInvalidateDelayed(delay)
        }
    }
    internal fun drawCooldown(canvas: Canvas, bounds: RectF, reading: SlotReading, alpha: Int) {
        // Pixel-bar readings can know the fraction before the seconds; draw the sweep alone then.
        if (reading.remaining <= 0f) return
        val x = bounds.centerX()
        val y = bounds.centerY()
        val side = minOf(bounds.width(), bounds.height())
        val radius = side * .72f
        circle.set(x-radius, y-radius, x+radius, y+radius)
        paint.style = Paint.Style.FILL; paint.color = Color.BLACK; paint.alpha = (alpha * .64f).toInt()
        val saved = canvas.save()
        canvas.clipRect(bounds)
        val sweep = 360f * reading.remaining
        canvas.drawArc(circle, 270f - sweep, sweep, true, paint)
        canvas.restoreToCount(saved)
        if (reading.seconds > 0f) drawNumber(canvas, ceil(reading.seconds).toInt().toString(), x, y, side*.48f, alpha)
    }
    private fun drawNumber(c: Canvas, text: String, x: Float, y: Float, size: Float, alpha: Int) {
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paint.textSize = size; paint.textAlign = Paint.Align.CENTER
        val width = paint.measureText(text)
        if (width > size * 1.9f) paint.textSize *= size * 1.9f / width
        val baseline = y - (paint.ascent() + paint.descent()) * .5f
        paint.style = Paint.Style.STROKE; paint.strokeWidth = (size*.13f).coerceAtLeast(1f); paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.BLACK; paint.alpha = alpha; c.drawText(text, x, baseline, paint)
        paint.style = Paint.Style.FILL; paint.color = Color.WHITE; paint.alpha = alpha; c.drawText(text, x, baseline, paint)
    }
    /** Lower-right (or upper-right when a corner label occupies the lower-right) stack count. */
    internal fun drawCornerCount(c: Canvas, bounds: RectF, count: Int, alpha: Int, topRight: Boolean = false) {
        if (count <= 0) return
        val text = if (count > 999) "999+" else count.toString()
        val size = minOf(bounds.width(), bounds.height()) * .34f
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paint.textSize = size
        paint.textAlign = Paint.Align.RIGHT
        val x = bounds.right - size * .08f
        val y = if (topRight) bounds.top + size * .92f else bounds.bottom - size * .12f
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (size * .14f).coerceAtLeast(1f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.BLACK
        paint.alpha = alpha
        c.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(255, 236, 140)
        paint.alpha = alpha
        c.drawText(text, x, y, paint)
        paint.textAlign = Paint.Align.CENTER
    }

    /** Lower-right button label overlaid on a single action-bar slot with adjustable font scale. */
    internal fun drawCornerLabel(c: Canvas, bounds: RectF, text: String, labelScale: Float, alpha: Int) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || alpha <= 0) return
        val clampedScale = labelScale.coerceIn(0.5f, 2.5f)
        val side = minOf(bounds.width(), bounds.height())
        if (side < 2f) return
        val baseSize = side * .26f * clampedScale
        paint.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        paint.textSize = baseSize
        paint.textAlign = Paint.Align.RIGHT
        val maxWidth = bounds.width() * .92f
        val measured = paint.measureText(trimmed)
        if (measured > maxWidth && measured > 0f) {
            paint.textSize = baseSize * (maxWidth / measured)
        }
        val effectiveSize = paint.textSize
        val pad = maxOf(1.5f, side * .05f)
        val x = bounds.right - pad
        val y = bounds.bottom - pad - paint.descent() * .6f
        val saved = c.save()
        c.clipRect(bounds)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (effectiveSize * .18f).coerceAtLeast(1.5f)
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = Color.BLACK
        paint.alpha = alpha
        c.drawText(trimmed, x, y, paint)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        paint.alpha = alpha
        c.drawText(trimmed, x, y, paint)
        c.restoreToCount(saved)
        paint.textAlign = Paint.Align.CENTER
    }
}
