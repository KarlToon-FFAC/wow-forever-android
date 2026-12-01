package app.gamenative.ui.screen.xserver

import android.content.Context
import app.gamenative.actionbar.WowCharacter

/** The account number is the launcher's browser-login slot. Realm and name are
 * transmitted by the game. Length-prefix the realm to keep keys unambiguous. */
internal class CharacterLayoutBindings(context: Context) {
    private val prefs = context.getSharedPreferences("wow_character_layouts", Context.MODE_PRIVATE)

    private fun roleKey(account: Int, who: WowCharacter) = "$account/role/${who.realm.length}:${who.realm}${who.name}"

    private fun primaryKey(account: Int, who: WowCharacter?): String = when {
        who == null -> "$account/default"
        who.playerId.isNotEmpty() -> "$account/id/${who.playerId}"
        else -> roleKey(account, who)
    }

    fun get(account: Int, character: WowCharacter?): Int? {
        val primary = prefs.getInt(primaryKey(account, character), -1)
        if (primary >= 0) return primary
        if (character == null || character.playerId.isEmpty() || character.realm.isEmpty()) return null
        return prefs.getInt(roleKey(account, character), -1).takeIf { it >= 0 }
    }

    fun set(account: Int, character: WowCharacter?, layout: Int?) {
        val k = primaryKey(account, character)
        val edit = prefs.edit()
        if (character != null && character.playerId.isNotEmpty() && character.realm.isNotEmpty())
            edit.remove(roleKey(account, character))
        if (layout == null) edit.remove(k) else edit.putInt(k, layout)
        edit.apply()
    }

    fun resolve(account: Int, character: WowCharacter?, exists: (Int) -> Boolean): Int? {
        val role = character?.let { get(account, it) }?.takeIf(exists)
        if (role != null && character != null && character.playerId.isNotEmpty() &&
            !prefs.contains(primaryKey(account, character))) set(account, character, role)
        return role ?: get(account, null)?.takeIf(exists)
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
