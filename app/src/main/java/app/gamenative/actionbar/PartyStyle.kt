package app.gamenative.actionbar

import kotlin.math.pow

/** WoW class IDs as relayed by the addon, with their standard class tokens and Blizzard class colours. */
internal object PartyClasses {
    const val LAST = 13
    private val tokens = listOf("", "WARRIOR", "PALADIN", "HUNTER", "ROGUE", "PRIEST", "DEATHKNIGHT", "SHAMAN", "MAGE",
        "WARLOCK", "MONK", "DRUID", "DEMONHUNTER", "EVOKER")
    private val colors = intArrayOf(0, 0xC69B6D, 0xF48CBA, 0xAAD372, 0xFFF468, 0xFFFFFF, 0xC41E3A, 0x0070DD, 0x3FC7EB,
        0x8788EE, 0x00FF98, 0xFF7C0A, 0xA330C9, 0x33937F)
    /** Colour of a member whose class could not be read: neutral, so health is still shown. */
    const val UNKNOWN_COLOR = 0xFF9AA3AF.toInt()

    fun token(id: Int): String = tokens.getOrElse(id) { "" }
    fun id(token: String): Int = tokens.indexOf(token.uppercase()).coerceAtLeast(0)
    /** Opaque ARGB class colour; [UNKNOWN_COLOR] for class 0 or an unknown ID. */
    fun color(id: Int): Int = if (id in 1..LAST) 0xFF000000.toInt() or colors[id] else UNKNOWN_COLOR
}

/**
 * Colours and fill geometry for a party cell (radial sector, quick-direction wedge or grid tile).
 * The class colour fills only [healthFraction] of the cell (inner to outer on a wheel, bottom to top
 * on a tile); the rest keeps a darker, muted tint of the same class. Text is always white with a black
 * outline, so it stays crisp over a bright class colour (Priest, Rogue, Monk) and over the dark rest.
 * All maths is on plain ARGB ints so it runs in unit tests without android.graphics.
 */
internal data class PartyLook(
    val classColor: Int,
    /** Colour of the health portion. */
    val fill: Int,
    /** Colour of the missing-health portion. */
    val empty: Int,
    /** 0..1 share of the cell filled with [fill]; 1 while the health is unknown. */
    val healthFraction: Float,
    /** False while the health could not be read at all: the cell is then drawn full but washed out. */
    val healthKnown: Boolean,
    /** Thin line drawn at the health boundary (only between 0% and 100%), readable on the fill and the empty part. */
    val divider: Int,
    val stroke: Int,
    val strokeWidthScale: Float,
    val text: Int,
    val textOutline: Int,
) {
    companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
        private const val BASE = 0xFF0C0E12.toInt() // near black, so missing health stands out from the class colour
        private const val GREY = 0xFF6E6E6E.toInt()

        private fun a(c: Int) = c ushr 24 and 255
        private fun r(c: Int) = c shr 16 and 255
        private fun g(c: Int) = c shr 8 and 255
        private fun b(c: Int) = c and 255
        fun argb(alpha: Int, red: Int, green: Int, blue: Int) =
            (alpha.coerceIn(0, 255) shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or blue.coerceIn(0, 255)
        fun withAlpha(c: Int, alpha: Int) = argb(alpha, r(c), g(c), b(c))
        /** Channel-wise blend: [t] 0 gives [from], 1 gives [to]; the result is opaque. */
        fun mix(from: Int, to: Int, t: Float): Int {
            val k = t.coerceIn(0f, 1f)
            fun ch(x: Int, y: Int) = (x + (y - x) * k + .5f).toInt()
            return argb(255, ch(r(from), r(to)), ch(g(from), g(to)), ch(b(from), b(to)))
        }
        /** WCAG relative luminance, 0 black to 1 white. */
        fun luminance(c: Int): Double {
            fun lin(v: Int): Double { val s = v / 255.0; return if (s <= .03928) s / 12.92 else ((s + .055) / 1.055).pow(2.4) }
            return .2126 * lin(r(c)) + .7152 * lin(g(c)) + .0722 * lin(b(c))
        }
        /** WCAG contrast ratio, 1 (same) to 21 (black on white). */
        fun contrast(x: Int, y: Int): Double {
            val lx = luminance(x); val ly = luminance(y)
            return (maxOf(lx, ly) + .05) / (minOf(lx, ly) + .05)
        }
        /** Black or white, whichever reads better on [background] (always at least 4.5:1). */
        fun readableOn(background: Int): Int = if (contrast(WHITE, background) >= contrast(BLACK, background)) WHITE else BLACK

        /**
         * The look of a present member. [active] is the finger-selected cell; [healthPercent] is -1 when
         * unknown (drawn full). Dead or offline members lose their saturation.
         */
        fun of(classId: Int, healthPercent: Int, dead: Boolean, offline: Boolean, active: Boolean): PartyLook {
            val cls = PartyClasses.color(classId)
            val shown = if (dead || offline) mix(cls, GREY, .55f) else cls
            val known = healthPercent >= 0
            val fraction = if (known) healthPercent.coerceIn(0, 100) / 100f else 1f
            val bright = if (active) mix(shown, WHITE, .12f) else shown
            // Unknown health must never look like a healthy member: wash the class colour out.
            val fill = if (known) bright else mix(bright, BASE, .55f)
            val empty = mix(BASE, shown, if (active) .20f else .06f)
            val stroke = if (active) readableOn(fill) else withAlpha(shown, 255)
            return PartyLook(cls, withAlpha(fill, if (active) 255 else 246), withAlpha(empty, 246), fraction, known,
                withAlpha(readableOn(fill), 235), stroke, if (active) 2f else 1f, WHITE, BLACK)
        }
    }
}
