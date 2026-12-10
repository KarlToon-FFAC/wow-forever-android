package app.gamenative.actionbar

import androidx.test.core.app.ApplicationProvider
import android.content.Context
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
class SoftKeyboardAddonTest {
    @get:Rule val temp = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun install_enablesByDefaultAndReenablesDisabledCopy() {
        val addons = temp.newFolder("AddOns")
        val dir = SoftKeyboardAddon.install(context, addons)
        assertEquals(File(addons, SoftKeyboardAddon.FOLDER), dir)
        assertTrue(File(dir, "WFP_SoftKeyboard.toc").isFile)
        assertFalse(File(dir, "WFP_SoftKeyboard.toc.disabled").exists())
        assertEquals(SoftKeyboardAddon.FILES.toSortedSet(), dir.list()!!.toSortedSet())

        File(dir, "WFP_SoftKeyboard.toc").renameTo(File(dir, "WFP_SoftKeyboard.toc.disabled"))
        SoftKeyboardAddon.install(context, addons)
        assertTrue(File(dir, "WFP_SoftKeyboard.toc").isFile)
        assertFalse(File(dir, "WFP_SoftKeyboard.toc.disabled").exists())

        val lua = File(dir, "SoftKeyboard.lua").readText()
        assertTrue(lua.contains("local CELL, CELLS, HEIGHT = 1, 7, 2"))
        assertTrue(lua.contains("OnEditFocusGained"))
        assertTrue(lua.contains("OnEditFocusLost"))
        assertTrue(lua.contains("hookChatEditBoxes"))
    }
}
