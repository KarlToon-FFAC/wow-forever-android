package app.gamenative.actionbar

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.ui.screen.wow.AddonManager
import app.gamenative.ui.screen.wow.CurseForgeSource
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
class GamepadCursorFixAddonTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = Files.createTempDirectory("gcf").toFile()
    private val addons = File(root, "_classic_/Interface/AddOns")

    @After fun tearDown() { root.deleteRecursively() }

    private fun asset(name: String) = context.assets.open("${GamepadCursorFixAddon.ASSET_DIR}/$name").use { it.readBytes() }
    private fun installedNames(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).path }.toSortedSet()

    @Test fun freshInstallWritesEveryBundledFile() {
        val dir = GamepadCursorFixAddon.install(context, addons)
        assertEquals(File(addons, "GamepadCursorFix"), dir)
        assertEquals(GamepadCursorFixAddon.FILES.toSortedSet(), installedNames(dir))
        for (name in GamepadCursorFixAddon.FILES) assertArrayEquals(name, asset(name), File(dir, name).readBytes())
        // Installing again is a no-op on content.
        GamepadCursorFixAddon.install(context, addons)
        assertEquals(GamepadCursorFixAddon.FILES.toSortedSet(), installedNames(dir))
    }

    @Test fun userInstalledCopyIsOverwrittenAndStaleFilesRemoved() {
        val dir = File(addons, "GamepadCursorFix").apply { mkdirs() }
        File(dir, "GamepadCursorFix.toc").writeText("## Interface: 11507\n## Version: 1.2.0\nGamepadCursorFix.lua\nOld.lua\n")
        File(dir, "GamepadCursorFix.lua").writeText("-- old version\n")
        File(dir, "Old.lua").writeText("-- removed upstream\n")
        File(dir, "GamepadCursorFix.toc.disabled").writeText("## Interface: 11507\n")
        File(dir, "GamepadCursorFix/GamepadCursorFix.toc").apply { parentFile!!.mkdirs(); writeText("## doubled folder\n") }
        val other = File(addons, "Plater/Plater.toc").apply { parentFile!!.mkdirs(); writeText("## Interface: 16001\n") }

        GamepadCursorFixAddon.install(context, addons)

        assertEquals(GamepadCursorFixAddon.FILES.toSortedSet(), installedNames(dir))
        for (name in GamepadCursorFixAddon.FILES) assertArrayEquals(name, asset(name), File(dir, name).readBytes())
        assertEquals("## Interface: 16001\n", other.readText())
        assertEquals(listOf("GamepadCursorFix", "Plater"), addons.list()!!.sorted())
    }

    @Test fun caseVariantFolderIsReplacedByTheCanonicalOne() {
        val variant = File(addons, "gamepadcursorfix").apply { mkdirs() }
        File(variant, "GamepadCursorFix.lua").writeText("-- old\n")
        val files = mapOf("GamepadCursorFix.toc" to "## Interface: 16001\n".toByteArray(), "GamepadCursorFix.lua" to "-- new\n".toByteArray())

        val dir = GamepadCursorFixAddon.install(addons, files)

        assertEquals(listOf("GamepadCursorFix"), addons.list()!!.filterNot { it.startsWith(".") }.sorted())
        assertEquals(sortedSetOf("GamepadCursorFix.lua", "GamepadCursorFix.toc"), installedNames(dir))
        assertEquals("-- new\n", File(dir, "GamepadCursorFix.lua").readText())
    }

    @Test fun anotherFileInPlaceOfTheFolderIsReplaced() {
        addons.mkdirs()
        File(addons, "GamepadCursorFix").writeText("not a folder")
        val dir = GamepadCursorFixAddon.install(context, addons)
        assertTrue(dir.isDirectory)
        assertTrue(File(dir, "GamepadCursorFix.toc").isFile)
    }

    @Test fun tocTargetsWowForever1601AndLoadsItsLua() {
        val toc = String(asset("GamepadCursorFix.toc"))
        val interfaces = Regex("""(?m)^##\s*Interface:\s*(.+)$""").find(toc)!!.groupValues[1]
            .split(',').map { it.trim() }
        // WoW Forever 1.60.1 reports interface 16001 (the same line WFP_ActionBars.toc declares).
        assertTrue(interfaces.toString(), "16001" in interfaces)
        val ours = String(context.assets.open("actionbar/WFP_ActionBars.toc").use { it.readBytes() })
        assertTrue(ours.contains("16001"))
        val listed = toc.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        assertEquals(listOf("GamepadCursorFix.lua"), listed)
        listed.forEach { assertTrue(it, it in GamepadCursorFixAddon.FILES) }
        assertTrue(String(asset("LICENSE.txt")).contains("MIT License"))

        val dir = GamepadCursorFixAddon.install(context, addons)
        val parsed = AddonManager.readToc(AddonManager.findToc(dir)!!)!!
        assertEquals("16001", parsed.interfaceVersion)
        assertEquals("1.5.0", parsed.version)
    }

    @Test fun bundledIndexFindsGamepadCursorFix() {
        val index = CurseForgeSource.parseIndex(String(context.assets.open("curseforge-index.json").use { it.readBytes() }))
        for (query in listOf("gamepad cursor fix", "Gamepad Cursor", "gamepadcursorfix", "gamepad-cursor-fix")) {
            val hit = CurseForgeSource.matchIndex(index, query)
            assertEquals(query, listOf(1788574L), hit.map { it.id })
        }
        assertFalse(CurseForgeSource.matchIndex(index, "   ").isNotEmpty())
    }
}
