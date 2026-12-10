package app.gamenative.actionbar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.ui.screen.wow.InGameOrientation
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OrientationAssistAddonTest {
    @get:Rule val temp = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun install_enablesByDefaultAndWritesConstants() {
        val addons = temp.newFolder("AddOns")
        val dir = OrientationAssistAddon.install(context, addons, "1152x1152", "1920x1080")
        assertEquals(File(addons, OrientationAssistAddon.FOLDER), dir)
        assertTrue(File(dir, "WFP_OrientationAssist.toc").isFile)
        assertFalse(File(dir, "WFP_OrientationAssist.toc.disabled").exists())
        val constants = File(dir, OrientationAssistAddon.CONSTANTS).readText()
        assertEquals(InGameOrientation.constantsLua("1152x1152", "1920x1080"), constants)
        assertTrue(File(dir, "Orientation.lua").readText().contains("ALT-CTRL-SHIFT-F10"))
        assertTrue(File(dir, "Orientation.lua").readText().contains("ALT-CTRL-SHIFT-INSERT"))
    }

    @Test fun install_rewritesConstantsOnEachLaunch() {
        val addons = temp.newFolder("AddOns")
        OrientationAssistAddon.install(context, addons, "1000x1000", "1280x720")
        OrientationAssistAddon.install(context, addons, "1152x1152", "1920x1080")
        assertEquals(
            InGameOrientation.constantsLua("1152x1152", "1920x1080"),
            File(addons, "${OrientationAssistAddon.FOLDER}/${OrientationAssistAddon.CONSTANTS}").readText(),
        )
    }
}
