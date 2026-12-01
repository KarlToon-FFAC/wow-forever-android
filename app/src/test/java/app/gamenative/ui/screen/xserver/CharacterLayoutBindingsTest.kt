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
