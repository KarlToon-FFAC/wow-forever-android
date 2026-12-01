package app.gamenative.ui.screen.xserver

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.WowCharacter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CharacterLayoutBindingsTest {
    @Test fun realmHiddenCharactersHaveIndependentPersistentLayoutsAndKeepExactLegacyMatches() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = CharacterLayoutBindings(context)
        val first = WowCharacter("小号", "", "Player-X")
        val second = first.copy(playerId = "Player-Y")
        store.set(1, null, 2)
        store.set(1, WowCharacter("小号", "旧服"), 8)
        assertEquals(2, store.resolve(1, first) { true })
        assertEquals(8, store.resolve(1, first.copy(realm = "旧服")) { true })
        assertEquals(8, store.resolve(1, first) { true })
        store.set(1, second, 9)
        assertEquals(9, CharacterLayoutBindings(context).resolve(1, second) { true })
        assertEquals(8, store.resolve(1, first) { true })
        assertNull(store.resolve(2, first) { true })
        store.set(1, first, null)
        assertEquals(2, store.resolve(1, first) { true })
    }

    @Test fun localPickerOnlyListsCharacterFoldersAndKeepsSameNamesOnDifferentRealms() {
        val accounts = java.nio.file.Files.createTempDirectory("wow-roles").toFile()
        try {
            for (path in listOf("A/一服/小号/SavedVariables", "B/二服/小号/SavedVariables",
                    "A/SavedVariables/Junk/SavedVariables", "A/一服/Empty"))
                java.io.File(accounts, path).mkdirs()
            assertEquals(listOf(WowCharacter("小号", "一服"), WowCharacter("小号", "二服")),
                localWowCharacters(accounts))
        } finally { accounts.deleteRecursively() }
    }

    @Test fun picksRoleThenAccountThenManualAndPersistsAcrossSessions() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bindings = CharacterLayoutBindings(context)
        val main = WowCharacter("鬼头大王", "一服")
        val otherRealm = main.copy(realm = "二服")
        bindings.set(1, null, 0)
        bindings.set(2, null, 3)
        bindings.set(1, main, 6)
        bindings.set(2, main, 9)
        val reopened = CharacterLayoutBindings(context)
        fun resolve(slot: Int, who: WowCharacter?) = reopened.resolve(slot, who) { true }
        assertEquals(6, resolve(1, main))
        assertEquals(9, resolve(2, main))
        assertEquals(0, resolve(1, otherRealm))
        assertEquals(3, resolve(2, null))
        assertEquals(0, reopened.resolve(1, main) { it != 6 })
        CharacterLayoutBindings.removeLayout(context, 6)
        assertEquals(0, resolve(1, main))
        assertEquals(9, resolve(2, main))
        reopened.set(1, null, null)
        assertNull(resolve(1, main))
    }
}
