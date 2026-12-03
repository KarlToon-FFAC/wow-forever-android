package app.gamenative.haptics

import android.content.Context

/** Strength of the on-screen control click haptic ("控件点击微动"). */
enum class ClickHapticStrength { LIGHT, MEDIUM, STRONG;

    companion object {
        val DEFAULT = MEDIUM

        /** Unknown or corrupt stored values fall back to [DEFAULT] instead of failing. */
        @JvmStatic fun parse(name: String?): ClickHapticStrength =
            entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

/**
 * Shared-mechanics setting ("公共机制" tab): a keyboard-style micro tick when a touch control is tapped.
 * Off by default. Cached in memory and read on every touch, so a change applies immediately and the touch
 * path never blocks on SharedPreferences.
 */
object ClickHapticSettings {
    private const val PREFS = "wow_shared_mechanics"
    private const val KEY_ENABLED = "control_click_haptics"
    private const val KEY_STRENGTH = "control_click_haptics_strength"
    const val DEFAULT_ENABLED = false
    @Volatile private var cachedEnabled: Boolean? = null
    @Volatile private var cachedStrength: ClickHapticStrength? = null

    @JvmStatic fun isEnabled(context: Context): Boolean =
        cachedEnabled ?: prefs(context).getBoolean(KEY_ENABLED, DEFAULT_ENABLED).also { cachedEnabled = it }

    @JvmStatic fun setEnabled(context: Context, enabled: Boolean) {
        cachedEnabled = enabled
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    @JvmStatic fun strength(context: Context): ClickHapticStrength =
        cachedStrength ?: ClickHapticStrength.parse(prefs(context).getString(KEY_STRENGTH, null)).also { cachedStrength = it }

    @JvmStatic fun setStrength(context: Context, strength: ClickHapticStrength) {
        cachedStrength = strength
        prefs(context).edit().putString(KEY_STRENGTH, strength.name).apply()
    }

    /** Forgets the in-memory copy so the next read comes from storage (tests, process restart). */
    internal fun clearCache() { cachedEnabled = null; cachedStrength = null }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
