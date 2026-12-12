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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class NavigationAssistAddonTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = Files.createTempDirectory("nav").toFile()
    private val addons = File(root, "_forever_/Interface/AddOns")

    private val expectedPacks = listOf(
        "WFP_NavObs_0_3_3",
        "WFP_NavObs_0_3_4",
        "WFP_NavObs_0_3_5",
        "WFP_NavObs_0_3_6",
        "WFP_NavObs_0_3_7",
        "WFP_NavObs_0_4_2",
        "WFP_NavObs_0_4_3",
        "WFP_NavObs_0_4_4",
        "WFP_NavObs_0_4_5",
        "WFP_NavObs_0_4_6",
        "WFP_NavObs_0_4_7",
        "WFP_NavObs_0_5_2",
        "WFP_NavObs_0_5_3",
        "WFP_NavObs_0_5_4",
        "WFP_NavObs_0_5_5",
        "WFP_NavObs_0_5_6",
        "WFP_NavObs_1_0_0",
        "WFP_NavObs_1_3_1",
        "WFP_NavObs_1_3_2",
        "WFP_NavObs_1_3_3",
        "WFP_NavObs_1_3_4",
        "WFP_NavObs_1_3_5",
        "WFP_NavObs_1_3_6",
        "WFP_NavObs_1_4_1",
        "WFP_NavObs_1_4_2",
        "WFP_NavObs_1_4_3",
        "WFP_NavObs_1_4_4",
        "WFP_NavObs_1_4_5",
        "WFP_NavObs_1_4_6",
        "WFP_NavObs_1_5_1",
        "WFP_NavObs_1_5_2",
        "WFP_NavObs_1_5_3",
        "WFP_NavObs_1_5_4",
        "WFP_NavObs_1_5_5",
        "WFP_NavObs_1_5_6",
        "WFP_NavObs_1_6_2",
        "WFP_NavObs_2991_3_2",
        "WFP_NavObs_2991_3_3",
    )

    @After fun tearDown() {
        root.deleteRecursively()
        NavigationAutoRun.resetForTest()
    }

    private fun asset(name: String) = context.assets.open("${NavigationAssistAddon.ASSET_DIR}/$name").use { it.readBytes() }
    private fun packAsset(pack: String, name: String) = context.assets.open("bundled-addons/$pack/$name").use { it.readBytes() }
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
        assertEquals(38, expectedPacks.size)
        for (pack in expectedPacks) {
            val packDir = File(addons, pack)
            assertTrue("$pack directory missing", packDir.isDirectory)
            assertTrue("$pack.toc.disabled missing", File(packDir, "$pack.toc.disabled").isFile)
            assertFalse("$pack.toc must stay disabled on fresh install", File(packDir, "$pack.toc").exists())
            assertArrayEquals("$pack.toc.disabled", packAsset(pack, "$pack.toc"), File(packDir, "$pack.toc.disabled").readBytes())
            assertArrayEquals("$pack/Data.lua", packAsset(pack, "Data.lua"), File(packDir, "Data.lua").readBytes())
        }
        // Still disabled after a second install (no prior enable).
        NavigationAssistAddon.install(context, addons)
        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc").exists())
        for (pack in expectedPacks) {
            val packDir = File(addons, pack)
            assertTrue("$pack.toc.disabled missing after reinstall", File(packDir, "$pack.toc.disabled").isFile)
            assertFalse("$pack.toc must stay disabled after reinstall", File(packDir, "$pack.toc").exists())
        }
    }

    @Test fun previouslyEnabledInstallStaysEnabled() {
        val dir = File(addons, "WFP_NavigationAssist").apply { mkdirs() }
        File(dir, "WFP_NavigationAssist.toc").writeText("## Interface: 16001\nGeometry.lua\n")
        File(dir, "Geometry.lua").writeText("-- old\n")
        NavigationAssistAddon.install(context, addons)
        assertTrue(File(dir, "WFP_NavigationAssist.toc").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc.disabled").exists())
        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
        for (pack in expectedPacks) {
            val packDir = File(addons, pack)
            val toc = File(packDir, "$pack.toc")
            assertTrue("$pack.toc must stay enabled when main addon is enabled", toc.isFile)
            assertFalse("$pack.toc.disabled must not remain when enabled", File(packDir, "$pack.toc.disabled").exists())
            assertEquals(sortedSetOf("$pack.toc", "Data.lua"), installedNames(packDir))
            val parsed = AddonManager.readToc(toc)
            assertNotNull("$pack.toc must parse via AddonManager.readToc", parsed)
            assertEquals("16001", parsed!!.interfaceVersion)
        }
    }

    @Test fun reinstallWhileDisabledReDisablesStaleEnabledNavObsTocs() {
        val dir = NavigationAssistAddon.install(context, addons)
        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
        for (stalePack in listOf("WFP_NavObs_0_4_4", "WFP_NavObs_1_3_3")) {
            val packDir = File(addons, stalePack)
            File(packDir, "$stalePack.toc.disabled").delete()
            File(packDir, "$stalePack.toc").writeText("## Interface: 16001\n## LoadOnDemand: 1\nData.lua\n")
        }

        NavigationAssistAddon.install(context, addons)

        assertTrue(File(dir, "WFP_NavigationAssist.toc.disabled").isFile)
        assertFalse(File(dir, "WFP_NavigationAssist.toc").exists())
        for (pack in expectedPacks) {
            val packDir = File(addons, pack)
            assertTrue("$pack.toc.disabled must be present", File(packDir, "$pack.toc.disabled").isFile)
            assertFalse("stale enabled $pack.toc must be re-disabled", File(packDir, "$pack.toc").exists())
        }
    }

    @Test fun staleCopyDisabledTocAndRuntimeRequestAreReplaced() {
        val dir = File(addons, "WFP_NavigationAssist").apply { mkdirs() }
        File(dir, "WFP_NavigationAssist.toc").writeText("## Interface: 11507\nOld.lua\n")
        File(dir, "Old.lua").writeText("-- removed\n")
        File(dir, "WFP_NavigationAssist.toc.disabled").writeText("## Interface: 16001\n")
        File(dir, NavigationAutoRun.REQUEST_NAME).writeText("1\n1\n")
        val other = File(addons, "AzerothGPS/AzerothGPS.toc").apply { parentFile!!.mkdirs(); writeText("## Interface: 16001\n") }
        val stalePackDir = File(addons, "WFP_NavObs_99_0_0").apply { mkdirs() }
        File(stalePackDir, "WFP_NavObs_99_0_0.toc").writeText("## Interface: 16001\nData.lua\n")
        File(stalePackDir, "Data.lua").writeText("-- stale\n")
        val packExtra = File(addons, "WFP_NavObs_0_4_4/ExtraStale.lua").apply { parentFile!!.mkdirs(); writeText("-- stale\n") }

        NavigationAssistAddon.install(context, addons)

        assertEquals(NavigationAssistAddon.FILES.toSortedSet(), installedNames(dir))
        assertEquals("## Interface: 16001\n", other.readText())
        assertFalse(File(dir, NavigationAutoRun.REQUEST_NAME).exists())
        assertFalse("unknown WFP_NavObs_99_0_0 pack must be removed", stalePackDir.exists())
        assertFalse("stale file inside pack must be removed", packExtra.exists())
        assertEquals((listOf("AzerothGPS", "WFP_NavigationAssist") + expectedPacks).sorted(), addons.list()!!.sorted())
    }

    @Test fun tocLoadsOnWowForeverAndDoesNotBundleAzerothGps() {
        val toc = String(asset("WFP_NavigationAssist.toc"))
        assertTrue(toc.contains("16001"))
        assertTrue(toc.contains("0.3.0"))
        assertTrue(toc.contains("WFP_NavigationAssistDB"))
        val listed = toc.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(listOf("Geometry.lua", "Obstacles.lua", "Navigation.lua"), listed)
        listed.forEach { assertTrue(it, it in NavigationAssistAddon.FILES) }
        assertFalse(toc.contains("AzerothGPS.lua"))

        val obstacles = String(asset("Obstacles.lua"), Charsets.UTF_8)
        assertFalse("Obstacles.lua must not have UTF-8 BOM", obstacles.startsWith("\uFEFF"))
        assertTrue(obstacles.contains("WFP_NavObstacles"))
        assertTrue(obstacles.contains("LoadAddOn"))
        assertTrue(obstacles.contains("IsAddOnLoaded"))
        assertTrue(obstacles.contains("stampContact"))
        assertTrue(obstacles.contains("planDetour"))
        assertTrue(obstacles.contains("MAX_REGIONS"))
        assertTrue(obstacles.contains("MAX_CHUNKS"))
        assertFalse(obstacles.contains("ToggleAutoRun"))
        assertFalse(obstacles.contains("TurnLeftStart"))
        assertFalse(obstacles.contains("TurnRightStart"))
        assertFalse(obstacles.contains("FlipCameraYaw"))
        assertFalse(obstacles.contains("SetBinding("))

        val navigation = String(asset("Navigation.lua"), Charsets.UTF_8)
        assertTrue(navigation.contains("hud:Hide()"))
        assertTrue(navigation.contains("state = \"OFF\""))
        assertTrue(navigation.contains("userHid = true"))
        assertTrue(navigation.contains("holdStop = false"))
        assertTrue(navigation.contains("WFP_NavObstacles"))
        assertTrue(navigation.contains("planDetour"))
        assertTrue(navigation.contains("stampContact"))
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

    @Test fun allNavObsPacksHaveValidTocAndDashFreeOneTilePerLineData() {
        val tileLineRegex = Regex("""^\s*\[(\d+)]\s*=\s*"([^"]*)"\s*,?\s*$""")
        val rleAllowedRegex = Regex("""^[0-9A-Za-z+$.!;*]*$""")
        val tilesByContinent = LinkedHashMap<String, Int>()
        var totalTiles = 0

        for (pack in expectedPacks) {
            val cont = pack.removePrefix("WFP_NavObs_").substringBefore('_')
            val tocText = String(packAsset(pack, "$pack.toc"), Charsets.UTF_8)
            assertFalse("$pack.toc must not have UTF-8 BOM", tocText.startsWith("\uFEFF"))
            assertTrue("$pack.toc missing Interface: 16001", tocText.contains("## Interface: 16001"))
            assertTrue("$pack.toc missing LoadOnDemand: 1", tocText.contains("## LoadOnDemand: 1"))
            assertTrue(
                "$pack.toc missing Dependencies: WFP_NavigationAssist",
                tocText.contains("## Dependencies: WFP_NavigationAssist"),
            )
            val tocFiles = tocText.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
            assertEquals("$pack.toc file list", listOf("Data.lua"), tocFiles)

            val dataText = String(packAsset(pack, "Data.lua"), Charsets.UTF_8)
            assertFalse("$pack/Data.lua must not have UTF-8 BOM", dataText.startsWith("\uFEFF"))
            var packTiles = 0
            for ((idx, line) in dataText.lines().withIndex()) {
                val trimmed = line.trim()
                val skipLine = trimmed.isEmpty() ||
                    trimmed.startsWith("--") ||
                    trimmed.startsWith("local ") ||
                    trimmed.startsWith("WFP_NavObsData") ||
                    trimmed.startsWith("d[") ||
                    trimmed == "}"
                if (skipLine) {
                    continue
                }
                val match = tileLineRegex.matchEntire(line)
                assertNotNull("$pack/Data.lua:${idx + 1} must be one tile per line: $trimmed", match)
                val rle = match!!.groupValues[2]
                assertFalse("$pack/Data.lua:${idx + 1} RLE must not contain '-'", rle.contains('-'))
                assertTrue("$pack/Data.lua:${idx + 1} RLE contains invalid chars", rleAllowedRegex.matches(rle))
                assertEquals("$pack/Data.lua:${idx + 1} must have 64 micro-chunk tokens", 64, rle.split(';').size)
                packTiles += 1
            }
            assertTrue("$pack/Data.lua must contain at least 1 tile", packTiles > 0)
            tilesByContinent[cont] = (tilesByContinent[cont] ?: 0) + packTiles
            totalTiles += packTiles
        }

        assertEquals(487, tilesByContinent["0"])
        assertEquals(657, tilesByContinent["1"])
        assertEquals(27, tilesByContinent["2991"])
        assertEquals(1171, totalTiles)
    }
}
