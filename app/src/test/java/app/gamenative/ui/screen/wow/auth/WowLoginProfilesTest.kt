package app.gamenative.ui.screen.wow.auth

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WowLoginProfilesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("battle_net_browser_login", Context.MODE_PRIVATE)

    @Test fun existingLoginStartsInOriginalSlot() {
        prefs.edit().clear().putBoolean("enabled", true).commit()
        assertEquals(1, WowLoginProfiles.current(context))
        assertFalse(WowLoginProfiles.hasTwoAccounts(context))
        assertTrue(BattleNetBrowserLogin.enabled(context))
    }

    @Test fun returningToFirstSlotKeepsAccountPickerUntilSingleAccountIsRequested() {
        prefs.edit().clear().putInt("slot", 2).putBoolean("two_accounts", true).commit()
        assertEquals(2, WowLoginProfiles.current(context))
        WowLoginProfiles.select(context, 1)
        assertEquals(1, WowLoginProfiles.current(context))
        assertTrue(WowLoginProfiles.hasTwoAccounts(context))
        assertTrue(BattleNetBrowserLogin.enabled(context))
        WowLoginProfiles.singleAccount(context)
        assertFalse(WowLoginProfiles.hasTwoAccounts(context))
    }
}
