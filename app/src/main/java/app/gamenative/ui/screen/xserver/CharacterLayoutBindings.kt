package app.gamenative.ui.screen.xserver

import android.content.Context
import app.gamenative.actionbar.WowCharacter

/** The account number is the launcher's browser-login slot. Realm and name are
 * transmitted by the game. Length-prefix the realm to keep keys unambiguous. */
internal class CharacterLayoutBindings(context: Context) {
    private val prefs = context.getSharedPreferences("wow_character_layouts", Context.MODE_PRIVATE)

    private fun key(account: Int, character: WowCharacter?): String =
        if (character == null) "$account/default"
        else "$account/role/${character.realm.length}:${character.realm}${character.name}"

    fun get(account: Int, character: WowCharacter?): Int? =
        prefs.getInt(key(account, character), -1).takeIf { it >= 0 }

    fun set(account: Int, character: WowCharacter?, layout: Int?) {
        val k = key(account, character)
        val edit = prefs.edit()
        if (layout == null) edit.remove(k) else edit.putInt(k, layout)
        edit.apply()
    }

    fun resolve(account: Int, character: WowCharacter?, exists: (Int) -> Boolean): Int? =
        character?.let { get(account, it) }?.takeIf(exists) ?: get(account, null)?.takeIf(exists)

    companion object {
        @JvmStatic fun removeLayout(context: Context, layout: Int) {
            val prefs = CharacterLayoutBindings(context).prefs
            val edit = prefs.edit()
            prefs.all.filterValues { it == layout }.keys.forEach { edit.remove(it) }
            edit.apply()
        }
    }
}
