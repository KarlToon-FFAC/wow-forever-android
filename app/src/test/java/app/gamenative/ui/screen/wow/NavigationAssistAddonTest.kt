package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavigationAssistAddonTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = Files.createTempDirectory("nav-addon").toFile()
    private val addons = File(root, "_classic_/Interface/AddOns")

    @After fun tearDown() { root.deleteRecursively() }

    private fun asset(name: String) = context.assets.open("${NavigationAssistAddon.ASSET_DIR}/$name").use { it.readBytes() }
    private fun installedNames(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.toSortedSet()

    @Test fun freshInstallWritesTheBundledAddonEnabled() {
        val dir = NavigationAssistAddon.install(context, addons)
        assertEquals(File(addons, "WFP_NavigationAssist"), dir)
        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
        for (name in NavigationAssistAddon.FILES) assertArrayEquals(name, asset(name), File(dir, name).readBytes())
        val toc = String(asset("WFP_NavigationAssist.toc"))
        assertTrue(toc.contains("16001"))
        assertTrue(toc.contains("Geometry.lua"))
        assertTrue(toc.contains("Navigation.lua"))
        val lua = String(asset("Navigation.lua"))
        assertTrue(lua.contains("CTRL-SHIFT-F12"))
        assertTrue(lua.contains("hud:Show()"))
        assertFalse(lua.contains("BackdropTemplate"))
        assertFalse(lua.contains("需要先完成本次会话"))
        val parsed = AddonManager.readToc(AddonManager.findToc(dir)!!)!!
        assertEquals("16001", parsed.interfaceVersion)
        assertEquals("0.2.0", parsed.version)
    }

    @Test fun staleCopyAndDisabledTocAreReplaced() {
        val dir = File(addons, "WFP_NavigationAssist").apply { mkdirs() }
        File(dir, "WFP_NavigationAssist.toc.disabled").writeText("## Interface: 16001\n")
        File(dir, "Old.lua").writeText("-- removed\n")
        val other = File(addons, "AzerothGPS/AzerothGPS.toc").apply { parentFile!!.mkdirs(); writeText("## Interface: 16001\n") }

        NavigationAssistAddon.install(context, addons)

        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
        assertFalse(File(dir, "WFP_NavigationAssist.toc.disabled").exists())
        assertFalse(File(dir, "Old.lua").exists())
        assertEquals("## Interface: 16001\n", other.readText())
        assertEquals(listOf("AzerothGPS", "WFP_NavigationAssist"), addons.list()!!.sorted())
    }
}
