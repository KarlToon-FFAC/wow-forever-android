package app.gamenative.ui.screen.xserver

import kotlin.math.atan2

/** The first sector points up, followed by equally sized clockwise sectors. */
internal fun radialSlotIndex(dx: Float, dy: Float, deadZone: Float, count: Int): Int {
    if (count <= 0 || dx * dx + dy * dy < deadZone * deadZone) return -1
    val sweep = 360f / count
    val angle = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
    val clockwise = (angle + 450f + sweep / 2f) % 360f
    return (clockwise / sweep).toInt() % count
}

/**
 * A wheel keeps the angled sector after leaving the centre dead zone, even when the finger
 * travels past the drawn outer rim. Grid hit testing does not use this.
 */
internal fun wheelSlotIndex(dx: Float, dy: Float, deadZone: Float, count: Int): Int {
    if (!dx.isFinite() || !dy.isFinite()) return -1
    return radialSlotIndex(dx, dy, deadZone, count)
}
