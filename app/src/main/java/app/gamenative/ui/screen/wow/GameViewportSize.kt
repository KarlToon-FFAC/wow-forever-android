package app.gamenative.ui.screen.wow

import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val PORTRAIT_GAME_PERCENT = 45
internal const val PORTRAIT_CONTROLS_PERCENT = 100 - PORTRAIT_GAME_PERCENT

internal fun portraitScreenSize(windowWidth: Int, windowHeight: Int, rotateToPortrait: Boolean = true): String? {
    if (windowWidth <= 0 || windowHeight <= 0) return null
    val width = if (rotateToPortrait) minOf(windowWidth, windowHeight) else windowWidth
    val height = if (rotateToPortrait) maxOf(windowWidth, windowHeight) else windowHeight
    val gameHeight = (height.toLong() * PORTRAIT_GAME_PERCENT / 100).coerceAtLeast(1)
    // Align the render width upwards and keep the actual top pane's proportions.
    val renderWidth = (width.toLong() + 63) / 64 * 64
    val renderHeight = (gameHeight * renderWidth.toDouble() / width / 2).roundToInt().coerceAtLeast(1) * 2
    return "${renderWidth}x${renderHeight}"
}

// Landscape keeps the selected pixel budget, reshaped to fit the display.
internal fun fitScreenSize(baseSize: String, windowWidth: Int, windowHeight: Int): String {
    if (windowWidth <= 0 || windowHeight <= 0) return baseSize
    val (baseWidth, baseHeight) = baseSize.split("x").map { it.toInt() }
    val aspect = maxOf(windowWidth, windowHeight).toFloat() / minOf(windowWidth, windowHeight)
    val height = sqrt(baseWidth * baseHeight / aspect)
    val width = height * aspect
    return "${(width / 2).roundToInt() * 2}x${(height / 2).roundToInt() * 2}"
}
