package app.gamenative.ui.screen.xserver

import android.content.Context
import app.gamenative.actionbar.WowCharacter

/** Which screen orientation a bound control layout applies to. Legacy keys (no suffix) are portrait. */
enum class LayoutOrientation { PORTRAIT, LANDSCAPE }

/** The account number is the launcher's browser-login slot. Realm and name are
 * transmitted by the game. Length-prefix the realm to keep keys unambiguous.
 * Landscape keys insert `/land` after the account so existing portrait bindings stay intact. */
internal class CharacterLayoutBindings(context: Context) {
    private val prefs = context.getSharedPreferences("wow_character_layouts", Context.MODE_PRIVATE)

    private fun prefix(account: Int, orientation: LayoutOrientation) =
        if (orientation == LayoutOrientation.LANDSCAPE) "$account/land" else "$account"

    private fun roleKey(account: Int, who: WowCharacter, orientation: LayoutOrientation) =
        "${prefix(account, orientation)}/role/${who.realm.length}:${who.realm}${who.name}"

    private fun primaryKey(account: Int, who: WowCharacter?, orientation: LayoutOrientation): String {
        val root = prefix(account, orientation)
        return when {
            who == null -> "$root/default"
            who.playerId.isNotEmpty() -> "$root/id/${who.playerId}"
            else -> roleKey(account, who, orientation)
        }
    }

    fun get(account: Int, character: WowCharacter?, orientation: LayoutOrientation = LayoutOrientation.PORTRAIT): Int? {
        val primary = prefs.getInt(primaryKey(account, character, orientation), -1)
        if (primary >= 0) return primary
        if (character == null || character.playerId.isEmpty() || character.realm.isEmpty()) return null
        return prefs.getInt(roleKey(account, character, orientation), -1).takeIf { it >= 0 }
    }

    fun set(account: Int, character: WowCharacter?, layout: Int?,
            orientation: LayoutOrientation = LayoutOrientation.PORTRAIT) {
        val k = primaryKey(account, character, orientation)
        val edit = prefs.edit()
        if (character != null && character.playerId.isNotEmpty() && character.realm.isNotEmpty())
            edit.remove(roleKey(account, character, orientation))
        if (layout == null) edit.remove(k) else edit.putInt(k, layout)
        edit.apply()
    }

    fun resolve(account: Int, character: WowCharacter?, exists: (Int) -> Boolean): Int? =
        resolve(account, character, LayoutOrientation.PORTRAIT, exists)

    fun resolve(account: Int, character: WowCharacter?, orientation: LayoutOrientation,
                exists: (Int) -> Boolean): Int? {
        val role = character?.let { get(account, it, orientation) }?.takeIf(exists)
        if (role != null && character != null && character.playerId.isNotEmpty() &&
            !prefs.contains(primaryKey(account, character, orientation))) {
            set(account, character, role, orientation)
        }
        return role ?: get(account, null, orientation)?.takeIf(exists)
    }

    companion object {
        @JvmStatic fun removeLayout(context: Context, layout: Int) {
            val prefs = CharacterLayoutBindings(context).prefs
            val edit = prefs.edit()
            prefs.all.filterValues { it == layout }.keys.forEach { edit.remove(it) }
            edit.apply()
        }
    }
}
