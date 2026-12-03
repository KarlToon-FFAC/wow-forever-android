package app.gamenative.haptics

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ClickHapticSettingsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before @After fun reset() {
        context.getSharedPreferences("wow_shared_mechanics", Context.MODE_PRIVATE).edit().clear().commit()
        ClickHapticSettings.clearCache()
    }

    @Test
    fun isOptInWithMediumStrengthByDefault() {
        assertFalse(ClickHapticSettings.isEnabled(context))
        assertEquals(ClickHapticStrength.MEDIUM, ClickHapticSettings.strength(context))
    }

    @Test
    fun choicesSurviveARestartAndApplyImmediately() {
        ClickHapticSettings.setEnabled(context, true)
        ClickHapticSettings.setStrength(context, ClickHapticStrength.STRONG)
        assertTrue(ClickHapticSettings.isEnabled(context)) // in-memory copy, no prefs round trip
        ClickHapticSettings.clearCache()                   // process restart: read back from storage
        assertTrue(ClickHapticSettings.isEnabled(context))
        assertEquals(ClickHapticStrength.STRONG, ClickHapticSettings.strength(context))
        ClickHapticSettings.setEnabled(context, false)
        ClickHapticSettings.clearCache()
        assertFalse(ClickHapticSettings.isEnabled(context))
    }

    @Test
    fun corruptStoredStrengthFallsBackToDefault() {
        context.getSharedPreferences("wow_shared_mechanics", Context.MODE_PRIVATE)
            .edit().putString("control_click_haptics_strength", "THUNDER").commit()
        assertEquals(ClickHapticStrength.MEDIUM, ClickHapticSettings.strength(context))
        assertEquals(ClickHapticStrength.LIGHT, ClickHapticStrength.parse("LIGHT"))
        assertEquals(ClickHapticStrength.MEDIUM, ClickHapticStrength.parse(null))
    }
}
