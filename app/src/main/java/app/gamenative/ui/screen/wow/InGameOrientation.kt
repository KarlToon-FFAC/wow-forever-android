package app.gamenative.ui.screen.wow

/**
 * Pure helpers for switching portrait handheld ↔ landscape while the game is running.
 * Display metrics and the landscape pixel budget decide both target sizes; the active
 * mode is the one written into container.screenSize / Config.wtf at launch or after a switch.
 */
object InGameOrientation {
    const val PREFS_PORTRAIT_CONTROLS = "portrait_controls"
    const val EXTRA_PORTRAIT_SIZE = "ingamePortraitScreenSize"
    const val EXTRA_LANDSCAPE_SIZE = "ingameLandscapeScreenSize"

    fun parseSize(value: String): Pair<Int, Int>? {
        val parts = value.lowercase().split('x')
        if (parts.size != 2) return null
        val w = parts[0].toIntOrNull() ?: return null
        val h = parts[1].toIntOrNull() ?: return null
        if (w <= 0 || h <= 0) return null
        return w to h
    }

    /** Resolves the Wine/WoW desktop size for [portrait] given the current window and budget. */
    fun targetScreenSize(
        portrait: Boolean,
        windowWidth: Int,
        windowHeight: Int,
        landscapeBaseSize: String,
        rotateToPortrait: Boolean = true,
    ): String? {
        if (windowWidth <= 0 || windowHeight <= 0) return null
        return if (portrait) {
            portraitScreenSize(windowWidth, windowHeight, rotateToPortrait)
        } else {
            fitScreenSize(landscapeBaseSize, windowWidth, windowHeight)
        }
    }

    /**
     * Picks which stored size to apply when flipping to [toPortrait].
     * Falls back to recomputing from the window when a stored value is missing.
     */
    fun sizeForSwitch(
        toPortrait: Boolean,
        storedPortrait: String?,
        storedLandscape: String?,
        windowWidth: Int,
        windowHeight: Int,
        landscapeBaseSize: String,
    ): String? {
        val stored = if (toPortrait) storedPortrait else storedLandscape
        if (!stored.isNullOrBlank() && parseSize(stored) != null) return stored
        return targetScreenSize(toPortrait, windowWidth, windowHeight, landscapeBaseSize)
    }

    fun constantsLua(portraitSize: String, landscapeSize: String): String =
        buildString {
            appendLine("-- Rewritten by the launcher on every prepareLaunch with both orientation targets.")
            appendLine("WFP_OrientationAssist_Portrait = \"$portraitSize\"")
            appendLine("WFP_OrientationAssist_Landscape = \"$landscapeSize\"")
        }
}
