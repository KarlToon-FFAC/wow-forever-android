package app.gamenative.ui.screen.wow.auth

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Slot one uses the original WebView profile, including sessions created before the upgrade. */
internal object WowLoginProfiles {
    private const val SECOND_PROFILE = "wow-battlenet-2"
    private fun prefs(context: Context) = context.getSharedPreferences("battle_net_browser_login", Context.MODE_PRIVATE)

    fun current(context: Context) = if (prefs(context).getInt("slot", 1) == 2) 2 else 1

    fun hasTwoAccounts(context: Context) = prefs(context).getBoolean("two_accounts", false)

    fun supportsSecond() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    fun select(context: Context, slot: Int) {
        require(slot == 1 || (slot == 2 && supportsSecond()))
        val edit = prefs(context).edit().putInt("slot", slot).putBoolean("enabled", true)
        if (slot == 2) edit.putBoolean("two_accounts", true)
        edit.apply()
    }

    fun singleAccount(context: Context) {
        prefs(context).edit().putInt("slot", 1).putBoolean("two_accounts", false).putBoolean("enabled", true).apply()
    }

    fun bind(view: WebView, slot: Int) {
        if (slot == 2) WebViewCompat.setProfile(view, SECOND_PROFILE)
    }

    fun signOut(slot: Int, complete: () -> Unit) {
        val profile = if (slot == 2) ProfileStore.getInstance().getOrCreateProfile(SECOND_PROFILE) else null
        val cookies = profile?.cookieManager ?: CookieManager.getInstance()
        val storage = profile?.webStorage ?: WebStorage.getInstance()
        storage.deleteAllData()
        cookies.removeAllCookies {
            cookies.flush()
            complete()
        }
    }
}
