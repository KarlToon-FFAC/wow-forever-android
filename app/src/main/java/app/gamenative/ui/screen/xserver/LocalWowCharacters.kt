package app.gamenative.ui.screen.xserver

import app.gamenative.actionbar.WowCharacter
import java.io.File

/** Names for an explicit picker only. Directory timestamps do not identify the active character. */
internal fun localWowCharacters(accounts: File): List<WowCharacter> {
    fun directories(parent: File) = parent.listFiles { f -> f.isDirectory }.orEmpty()
    val result = mutableSetOf<WowCharacter>()
    for (account in directories(accounts)) {
        for (realm in directories(account)) {
            if (realm.name.equals("SavedVariables", true)) continue
            for (role in directories(realm)) {
                val isRole = File(role, "SavedVariables").isDirectory ||
                    listOf("config-cache.wtf", "bindings-cache.wtf", "layout-local.txt", "macros-cache.txt")
                        .any { File(role, it).isFile }
                if (isRole) result.add(WowCharacter(role.name, realm.name))
            }
        }
    }
    return result.sortedWith(compareBy({ it.name }, { it.realm }))
}
