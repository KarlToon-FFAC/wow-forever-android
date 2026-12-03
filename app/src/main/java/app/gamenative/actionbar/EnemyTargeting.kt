package app.gamenative.actionbar

import android.content.Context

/** How releasing a radial enemy number selects that unit in game. */
enum class EnemyTargetingMode {
    /** Click the number's health-bar marker; fall back to cycling when it is hidden or unconfirmed. */
    CLICK,
    /** Cycle "target nearest enemy" until the number is targeted. */
    TAB,
}

/**
 * Mouse button an automated nameplate click uses. In WoW a left click on a nameplate selects the unit; a
 * right click selects it too and then acts on it (starts auto-attack on an enemy, talks to an NPC).
 */
enum class NameplateClickButton { LEFT, RIGHT }

/** Shared-mechanics setting ("公共机制" tab). Read on every release, so a change applies immediately. */
object EnemyTargeting {
    private const val PREFS = "wow_shared_mechanics"
    private const val KEY_MODE = "enemy_targeting_mode"
    private const val KEY_BUTTON = "enemy_nameplate_click_button"
    val DEFAULT = EnemyTargetingMode.CLICK
    /** Nameplate selection buttons (radial enemy numbers, nearby-enemy menus) left-click by default. */
    val DEFAULT_BUTTON = NameplateClickButton.LEFT
    @Volatile private var cached: EnemyTargetingMode? = null
    @Volatile private var cachedButton: NameplateClickButton? = null

    @JvmStatic fun mode(context: Context): EnemyTargetingMode = cached ?: load(context).also { cached = it }

    @JvmStatic fun setMode(context: Context, mode: EnemyTargetingMode) {
        cached = mode
        prefs(context).edit().putString(KEY_MODE, mode.name).apply()
    }

    /** Button the nameplate selection buttons click with in [EnemyTargetingMode.CLICK] mode. */
    @JvmStatic fun clickButton(context: Context): NameplateClickButton =
        cachedButton ?: loadButton(context).also { cachedButton = it }

    @JvmStatic fun setClickButton(context: Context, button: NameplateClickButton) {
        cachedButton = button
        prefs(context).edit().putString(KEY_BUTTON, button.name).apply()
    }

    /** Forgets the in-memory copy so the next read comes from storage (tests, process restart). */
    internal fun clearCache() { cached = null; cachedButton = null }

    private fun load(context: Context): EnemyTargetingMode =
        prefs(context).getString(KEY_MODE, null)?.let { name -> EnemyTargetingMode.entries.firstOrNull { it.name == name } } ?: DEFAULT

    private fun loadButton(context: Context): NameplateClickButton =
        prefs(context).getString(KEY_BUTTON, null)?.let { name -> NameplateClickButton.entries.firstOrNull { it.name == name } } ?: DEFAULT_BUTTON

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
