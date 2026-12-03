package app.gamenative.ui.screen.xserver

import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Horizontal space available for a wheel-sector label, in the same units as [outerRadius].
 *
 * The naive sector chord `2 * textRadius * sin(sweep / 2)` collapses to 0 when there is a
 * single slot (sweep = 360°, sin(180°) = 0), which forced the label down to a one-character
 * fallback. A full ring is therefore measured from the outer rim's horizontal span at the
 * label radius (~1.5× the outer radius for the default geometry). Wider sectors that would
 * exceed that span are capped the same way; narrower ones use the tangent width between the
 * two bounding rays so 1–8 slot widths stay smooth and stay inside the ring.
 */
internal fun wheelLabelMaxWidth(
    slotCount: Int,
    outerRadius: Float,
    textRadius: Float,
    padding: Float,
): Float {
    if (slotCount <= 0 || outerRadius <= 0f || textRadius <= 0f) return 0f
    val ringSpan = ringLabelSpan(outerRadius, textRadius, padding)
    // A single 360° slot makes tan(sweep / 2) = tan(180°) = 0, the same degeneration as the
    // chord formula; use the ring span at the (usually top) label position instead.
    if (slotCount == 1) return ringSpan
    val halfSweepRad = Math.toRadians(180.0 / slotCount)
    val sectorWidth = 2f * textRadius * tan(halfSweepRad).toFloat()
    if (!sectorWidth.isFinite() || sectorWidth <= 0f) return ringSpan
    return min(ringSpan, (sectorWidth - padding).coerceAtLeast(0f))
}

/**
 * Width of the ring at [textRadius], inset by [padding], so a centred label stays inside
 * the outer rim and — with the default radii — clear of the inner cancel circle.
 */
internal fun ringLabelSpan(outerRadius: Float, textRadius: Float, padding: Float): Float {
    val half = if (textRadius >= outerRadius) {
        0f
    } else {
        sqrt((outerRadius * outerRadius - textRadius * textRadius).toDouble()).toFloat()
    }
    return (2f * half - padding).coerceAtLeast(0f)
}
