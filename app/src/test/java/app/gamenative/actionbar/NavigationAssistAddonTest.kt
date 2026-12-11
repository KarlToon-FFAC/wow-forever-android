package app.gamenative.actionbar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.ui.screen.wow.AddonManager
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
    private val root = Files.createTempDirectory("nav").toFile()
    private val addons = File(root, "_forever_/Interface/AddOns")

    @After fun tearDown() {
        root.deleteRecursively()
        NavigationAutoRun.resetForTest()
    }

    private fun asset(name: String) = context.assets.open("${NavigationAssistAddon.ASSET_DIR}/$name").use { it.readBytes() }
    private fun installedNames(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.toSortedSet()

    @Test fun freshInstallWritesTheBundleAndLeavesItDisabled() {
        val dir = NavigationAssistAddon.install(context, addons)
        assertEquals(File(addons, "WFP_NavigationAssist"), dir)
        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc").exists())
        for (name in NavigationAssistAddon.FILES) {
            if (name.endsWith(".toc")) {
                assertArrayEquals(name, asset(name), File(dir, "WFP_NavigationAssist.toc.disabled").readBytes())
            } else {
                assertArrayEquals(name, asset(name), File(dir, name).readBytes())
            }
        }
        // Still disabled after a second install (no prior enable).
        NavigationAssistAddon.install(context, addons)
        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc").exists())
    }

    @Test fun previouslyEnabledInstallStaysEnabled() {
        val dir = File(addons, "WFP_NavigationAssist").apply { mkdirs() }
        File(dir, "WFP_NavigationAssist.toc").writeText("## Interface: 16001\nGeometry.lua\n")
        File(dir, "Geometry.lua").writeText("-- old\n")
        NavigationAssistAddon.install(context, addons)
        assertTrue(File(dir, "WFP_NavigationAssist.toc").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc.disabled").exists())
        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
    }

    @Test fun staleCopyDisabledTocAndRuntimeRequestAreReplaced() {
        val dir = File(addons, "WFP_NavigationAssist").apply { mkdirs() }
        File(dir, "WFP_NavigationAssist.toc").writeText("## Interface: 11507\nOld.lua\n")
        File(dir, "Old.lua").writeText("-- removed\n")
        File(dir, "WFP_NavigationAssist.toc.disabled").writeText("## Interface: 16001\n")
        File(dir, NavigationAutoRun.REQUEST_NAME).writeText("1\n1\n")
        val other = File(addons, "AzerothGPS/AzerothGPS.toc").apply { parentFile!!.mkdirs(); writeText("## Interface: 16001\n") }

        NavigationAssistAddon.install(context, addons)

        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
        assertEquals("## Interface: 16001\n", other.readText())
        assertFalse(File(dir, NavigationAutoRun.REQUEST_NAME).exists())
        assertEquals(listOf("AzerothGPS", "WFP_NavigationAssist"), addons.list()!!.sorted())
    }

    @Test fun tocLoadsOnWowForeverAndDoesNotBundleAzerothGps() {
        val toc = String(asset("WFP_NavigationAssist.toc"))
        assertTrue(toc.contains("16001"))
        assertTrue(toc.contains("0.3.0"))
        assertTrue(toc.contains("WFP_NavigationAssistDB"))
        val listed = toc.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(listOf("Geometry.lua", "Navigation.lua"), listed)
        listed.forEach { assertTrue(it, it in NavigationAssistAddon.FILES) }
        assertFalse(toc.contains("AzerothGPS.lua"))

        val navigation = String(asset("Navigation.lua"))
        assertTrue(navigation.contains("hud:Hide()"))
        assertTrue(navigation.contains("state = \"OFF\""))
        assertTrue(navigation.contains("userHid = true"))
        assertTrue(navigation.contains(NavigationAutoRun.CHORD))
        assertTrue(navigation.contains(NavigationAutoRun.CHORD_AUTORUN))
        assertTrue(navigation.contains(NavigationAutoRun.CHORD_JUMP))
        assertTrue(navigation.contains(NavigationAutoRun.CHORD_TURN_LEFT))
        assertTrue(navigation.contains(NavigationAutoRun.CHORD_TURN_RIGHT))
        assertTrue(navigation.contains("\"TOGGLEAUTORUN\""))
        assertTrue(navigation.contains("\"JUMP\""))
        assertTrue(navigation.contains("\"TURNLEFT\""))
        assertTrue(navigation.contains("\"TURNRIGHT\""))
        assertTrue(navigation.contains("requestLauncher(KIND_AUTORUN)"))
        assertTrue(navigation.contains("KIND_JUMP"))
        assertTrue(navigation.contains("updateUnstuck"))
        assertTrue(navigation.contains("routeCache"))
        assertTrue(navigation.contains("OnRouteChanged"))
        assertFalse(navigation.contains("if (IsSwimming and IsSwimming())"))
        assertTrue(navigation.contains("KIND_TURN_LEFT"))
        assertTrue(navigation.contains("KIND_TURN_RIGHT"))
        assertTrue(navigation.contains("WFP_NavAssistRequest"))
        assertTrue(navigation.contains("WFP_NavigationAssistClose"))
        assertTrue(navigation.contains("WFP_NavAssistMinimapButton"))
        assertTrue(navigation.contains("UnitIsGhost"))
        assertTrue(navigation.contains("\"TOPRIGHT\", -18, -1"))
        assertTrue(navigation.contains("hud:SetFrameStrata(\"MEDIUM\")"))
        assertTrue(navigation.contains("hud:SetClampedToScreen(true)"))
        assertTrue(navigation.contains("SPEED_LOW_DEBOUNCE_SEC"))
        assertFalse(navigation.contains("FALL_DEBOUNCE_SEC"))
        assertFalse(navigation.contains("PLAYER_REGEN_DISABLED"))
        assertFalse(navigation.contains("flags.speedUnreadable = true"))
        assertTrue(navigation.contains("motionEst"))
        assertTrue(navigation.contains("\"AnyDown\", \"AnyUp\""))
        assertTrue(navigation.contains("G.validJourney(api.Active(), journeyState, journey, isGhost, true)"))
        assertFalse(navigation.contains("pcall(ToggleAutoRun)"))
        assertFalse(navigation.contains("pcall(FlipCameraYaw"))
        assertFalse(navigation.contains("beginProbe"))
        assertFalse(navigation.contains("PROBE"))
        assertFalse(navigation.contains("SetBinding("))
        assertTrue(navigation.contains("无活动路线") || String(asset("Geometry.lua")).contains("无活动路线"))

        val dir = NavigationAssistAddon.install(context, addons)
        // Default-off install leaves `.toc.disabled`; findAnyToc still reads the bundle metadata.
        val parsed = AddonManager.readToc(AddonManager.findAnyToc(dir)!!)!!
        assertEquals("16001", parsed.interfaceVersion)
        assertEquals("0.3.0", parsed.version)
        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
    }
}
