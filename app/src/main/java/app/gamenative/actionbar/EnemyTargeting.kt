package app.gamenative.actionbar

import android.content.Context

/** How releasing a radial enemy number selects that unit in game. */
enum class EnemyTargetingMode {
    /** Click the number's health-bar marker; fall back to cycling when it is hidden or unconfirmed. */
    CLICK,
    /** Cycle "target nearest enemy" until the number is targeted. */
    TAB,
}

/** Shared-mechanics setting ("公共机制" tab). Read on every release, so a change applies immediately. */
object EnemyTargeting {
    private const val PREFS = "wow_shared_mechanics"
    private const val KEY_MODE = "enemy_targeting_mode"
    val DEFAULT = EnemyTargetingMode.CLICK
    @Volatile private var cached: EnemyTargetingMode? = null

    @JvmStatic fun mode(context: Context): EnemyTargetingMode = cached ?: load(context).also { cached = it }

    @JvmStatic fun setMode(context: Context, mode: EnemyTargetingMode) {
        cached = mode
        prefs(context).edit().putString(KEY_MODE, mode.name).apply()
    }

    /** Forgets the in-memory copy so the next read comes from storage (tests, process restart). */
    internal fun clearCache() { cached = null }

    private fun load(context: Context): EnemyTargetingMode =
        prefs(context).getString(KEY_MODE, null)?.let { name -> EnemyTargetingMode.entries.firstOrNull { it.name == name } } ?: DEFAULT

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
