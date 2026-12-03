package app.gamenative.actionbar

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Cooldown lengths in milliseconds keyed by action icon, learnt from readable numbers and settled fits. */
internal class CooldownDurations {
    private val totals = HashMap<Int, Float>()
    @Synchronized fun get(icon: Int): Float = if (icon == 0) 0f else totals[icon] ?: 0f
    @Synchronized fun put(icon: Int, totalMs: Float) { if (icon != 0 && totalMs > 0f) totals[icon] = totalMs }
}

/**
 * Turns pixel-bar fills (remaining fraction only) into a steady sweep and, once trustworthy, seconds.
 *
 * Combat cooldowns arrive as a 60-pixel strip (or a 12x12 swipe dial), so a single frame is only
 * accurate to about one pixel. Dividing a one- or two-pixel drop by a fraction of a second gave
 * wildly wrong rates at the start of every cast, which then flip-flopped between that guess and a
 * cached duration. Instead:
 *  - a cooldown that carried on from readable numbers keeps its exact end time;
 *  - a duration already known for the icon is used once the first [CONFIRM_MS] of decay agrees with it
 *    (a global cooldown on a long spell decays far too fast and is rejected);
 *  - otherwise a least-squares line over every sample of the run gives the rate, and numbers appear
 *    only after [FIT_WINDOW_MS] and a drop of [FIT_DROP] (about five pixels);
 *  - the end time is eased towards each new estimate, the sweep never moves backwards and seconds
 *    always equal sweep x duration, so they cannot jump independently.
 * Until a rate is trusted the sweep simply follows the measured fill and no seconds are shown.
 * Settled fits are remembered per icon so the next cast of the same spell shows seconds at once.
 */
internal class CooldownTracker(private val durations: CooldownDurations = CooldownDurations()) {
    private enum class Source { NONE, KNOWN, FIT }

    private var readableIcon = 0
    private var readableEnd = 0L

    private var running = false
    private var runIcon = 0
    private var runStart = 0L
    private var lastFill = 0f
    private var lastAt = 0L
    // Least-squares sums over (t ms since runStart, fill) for the current segment of the run.
    private var n = 0
    private var st = 0.0
    private var sf = 0.0
    private var stt = 0.0
    private var stf = 0.0
    private var firstAt = 0L
    private var firstFill = 0f

    private var source = Source.NONE
    private var knownRejected = false
    private var exactEnd = false
    private var total = 0f
    private var end = 0.0
    private var hasEnd = false
    private var shown = 1f

    @Synchronized fun clear() { readableIcon = 0; readableEnd = 0L; running = false }

    @Synchronized fun observe(reading: SlotReading, now: Long) {
        if (!reading.usesBar) {
            running = false
            if (reading.seconds > 0f && reading.remaining > .02f) {
                durations.put(reading.icon, reading.seconds / reading.remaining * 1000f)
                readableIcon = reading.icon
                readableEnd = now + (reading.seconds * 1000).toLong()
            } else if (reading.barMode and 8 != 0) readableEnd = 0L
            return
        }
        val fill = if (reading.barMode and 4 != 0) 0f else reading.bar
        if (fill <= .01f) { running = false; return }
        if (!running || fill > lastFill + .04f || reading.icon != runIcon) start(reading.icon, fill, now)
        else if (source != Source.NONE && hasEnd && abs(fill - predicted(now)) > CUT) {
            // Reduced, paused or hasted mid-run: keep the duration, re-anchor on fresh samples.
            if (source == Source.FIT) source = Source.KNOWN
            exactEnd = false; hasEnd = false
            resetSamples()
        }
        addSample(now, fill)
        lastFill = fill; lastAt = now
        update()
    }

    /** Null when the readable numbers apply. Otherwise seconds (0 = unknown) and remaining fraction. */
    @Synchronized fun estimate(reading: SlotReading, now: Long): Pair<Float, Float>? {
        if (!reading.usesBar) return null
        if (!running) return 0f to 0f
        if (source == Source.NONE || !hasEnd || total <= 0f) {
            shown = min(shown, lastFill)
            return 0f to shown
        }
        val fill = ((end - now) / total).toFloat().coerceIn(0f, 1f)
        shown = min(shown, fill)
        val seconds = if (total > GCD_MS) shown * total / 1000f else 0f
        return seconds to shown
    }

    private fun start(icon: Int, fill: Float, now: Long) {
        running = true; runIcon = icon; runStart = now
        source = Source.NONE; knownRejected = false; exactEnd = false; hasEnd = false; total = 0f
        shown = fill
        resetSamples()
        // A readable cooldown that simply carried on into combat keeps its exact end.
        val known = durations.get(icon)
        if (known > 0f && readableIcon == icon && readableEnd > now &&
            abs((readableEnd - now) / known - fill) < .06f) {
            source = Source.KNOWN; total = known; exactEnd = true
            end = readableEnd.toDouble(); hasEnd = true
        }
    }

    private fun resetSamples() { n = 0; st = 0.0; sf = 0.0; stt = 0.0; stf = 0.0 }

    private fun addSample(now: Long, fill: Float) {
        if (n == 0) { firstAt = now; firstFill = fill }
        val t = (now - runStart).toDouble()
        n++; st += t; sf += fill; stt += t * t; stf += t * fill
    }

    private fun predicted(now: Long): Float = ((end - now) / total).toFloat()

    private fun update() {
        val window = lastAt - firstAt
        val drop = firstFill - lastFill
        var fitTotal = 0.0
        var fitEnd = 0.0
        if (n >= 4 && window >= FIT_WINDOW_MS && drop >= FIT_DROP) {
            val den = n * stt - st * st
            if (den > 0.0) {
                val slope = (n * stf - st * sf) / den
                val intercept = (sf - slope * st) / n
                if (slope < 0.0) { fitTotal = -1.0 / slope; fitEnd = runStart - intercept / slope }
            }
        }
        val known = durations.get(runIcon)
        when (source) {
            Source.NONE -> {
                if (!knownRejected && known > 0f && window >= CONFIRM_MS) {
                    val expected = window / known
                    if (abs(drop - expected) <= .03f + expected * .25f) { source = Source.KNOWN; total = known }
                    else knownRejected = true
                }
                if (source == Source.NONE && fitTotal > 0.0) source = Source.FIT
            }
            Source.KNOWN -> if (!exactEnd && fitTotal > 0.0 && abs(fitTotal / total - 1.0) > .25) source = Source.FIT
            Source.FIT -> Unit
        }
        val target = when (source) {
            Source.NONE -> return
            Source.KNOWN -> if (exactEnd) end else runStart + st / n + total * (sf / n)
            Source.FIT -> {
                if (fitTotal <= 0.0) return
                total = fitTotal.toFloat()
                fitEnd
            }
        }
        if (!hasEnd || abs(target - end) > max(1500.0, total * .2)) end = target
        else end += (target - end) * EASE
        hasEnd = true
        if (source == Source.FIT && drop >= LEARN_DROP && total > GCD_MS) durations.put(runIcon, total)
    }

    private companion object {
        const val GCD_MS = 2200f
        const val CONFIRM_MS = 250L
        const val FIT_WINDOW_MS = 600L
        const val FIT_DROP = .08f
        const val LEARN_DROP = .25f
        const val CUT = .06f
        const val EASE = .3
    }
}
