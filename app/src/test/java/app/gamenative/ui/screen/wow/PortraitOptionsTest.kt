package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PortraitOptionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test fun oldSplitCanvasMigratesAndAddonIsDisabledOnNextLaunch() {
        val prefs = context.getSharedPreferences("wow_forever", Context.MODE_PRIVATE)
        assertFalse(availablePortraitCanvases.contains(PortraitCanvas.HUD_SPLIT))
        prefs.edit().putString("portrait_canvas", "HUD_SPLIT").commit()
        assertFalse(isHudSplitEnabled(context))
        assertEquals("SQUARE", prefs.getString("portrait_canvas", null))
        assertEquals(PortraitCanvas.SQUARE, selectedPortraitCanvas(context))
        prefs.edit().putString("portrait_canvas", "NATIVE").commit()
        assertEquals(PortraitCanvas.NATIVE, selectedPortraitCanvas(context))
        val addons = java.io.File(context.cacheDir, "testAddons")
        val mode = java.io.File(addons, "WFP_PortraitHUD/Mode.lua")
        mode.parentFile!!.mkdirs()
        mode.writeText("local _, state = ...\nstate.enabled = true\n")
        prepareHudAddon(context, addons, isHudSplitEnabled(context))
        assertTrue(mode.readText().contains("state.enabled = false"))
    }

    @Test fun oldShooterSettingsCannotReshowTheMouseButtonAfterProfileReload() {
        val wow = Container(CONTAINER_ID).apply { shooterConfig = """{"showRuntimeToggle":true}""" }
        assertFalse(effectiveShooterConfig(context, wow).showRuntimeToggle)
        saveWowMouseButton(context, true)
        assertTrue(effectiveShooterConfig(context, wow).showRuntimeToggle)
        saveWowMouseButton(context, false)
        assertFalse(effectiveShooterConfig(context, wow).showRuntimeToggle)
        assertTrue(effectiveShooterConfig(context, Container("other")).showRuntimeToggle)
    }
}
