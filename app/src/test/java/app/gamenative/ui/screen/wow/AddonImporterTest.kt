package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.charset.Charset
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class AddonImporterTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val addonsDir by lazy { File(tempFolder.root, "AddOns") }

    private fun zip(vararg entries: String): File {
        val file = tempFolder.newFile("addon${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream()).use { out ->
            entries.forEach { name ->
                out.putNextEntry(ZipEntry(name))
                out.write(name.toByteArray())
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun install_extractsEachTopLevelAddonWithItsBundledLibraries() {
        val installed = AddonImporter.install(
            zip(
                "DBM-Core/DBM-Core.toc",
                "DBM-Core/Libs/LibStub/LibStub.toc",
                "DBM-Core/Libs/LibStub/LibStub.lua",
                "DBM-StatusBarTimers/DBM-StatusBarTimers.toc",
            ),
            addonsDir,
        )

        assertEquals(listOf("DBM-Core", "DBM-StatusBarTimers"), installed)
        assertTrue(File(addonsDir, "DBM-Core/Libs/LibStub/LibStub.lua").isFile)
        assertFalse(File(addonsDir, "LibStub").exists())
    }

    @Test
    fun install_namesAWrappedAddonAfterItsToc() {
        val installed = AddonImporter.install(zip("MyAddon-main/MyAddon_Mainline.toc", "MyAddon-main/core.lua"), addonsDir)

        assertEquals(listOf("MyAddon"), installed)
        assertTrue(File(addonsDir, "MyAddon/core.lua").isFile)
    }

    @Test
    fun install_handlesATocAtTheRootAndIgnoresMacMetadata() {
        val installed = AddonImporter.install(
            zip("Bagnon.toc", "main.lua", "libs/AceAddon/AceAddon.toc", "__MACOSX/._Bagnon.toc", "._main.lua"),
            addonsDir,
        )

        assertEquals(listOf("Bagnon"), installed)
        assertTrue(File(addonsDir, "Bagnon/libs/AceAddon/AceAddon.toc").isFile)
        assertFalse(File(addonsDir, "Bagnon/._main.lua").exists())
    }

    @Test
    fun install_replacesAnOlderCopy() {
        File(addonsDir, "Details/old.lua").apply { parentFile?.mkdirs(); writeText("old") }

        AddonImporter.install(zip("Details/Details.toc", "Details/new.lua"), addonsDir)

        assertFalse(File(addonsDir, "Details/old.lua").exists())
        assertTrue(File(addonsDir, "Details/new.lua").isFile)
    }

    @Test
    fun install_rejectsZipsWithoutAddonsOrWithEscapingPaths() {
        assertThrows(IOException::class.java) { AddonImporter.install(zip("readme.txt"), addonsDir) }
        assertThrows(IOException::class.java) { AddonImporter.install(zip("Evil/Evil.toc", "Evil/../../escaped.lua"), addonsDir) }
        assertFalse(File(tempFolder.root, "escaped.lua").exists())
        assertThrows(IOException::class.java) { AddonImporter.install(zip("/QuestEcho/QuestEcho.toc", "/QuestEcho/a.lua"), addonsDir) }
    }

    @Test
    fun install_readsGbkNamesThatThePlatformZipFileRejects() {
        // Same layout as QuestEcho-5.1.0: GBK "bak专用", UTF-8 flag clear, Info-ZIP unicode path set.
        val archive = encodedZip(
            "QuestEcho/QuestEcho.toc" to "toc".toByteArray(),
            "QuestEcho/Core.lua" to "core".toByteArray(),
            "QuestEcho/bak专用/pre-504/QuestEcho.toc" to "old".toByteArray(),
            "QuestEcho/bak专用/note.lua" to "note".toByteArray(),
        )
        val rejected = assertThrows(IOException::class.java) { ZipFile(archive).close() }
        val message = rejected.message.orEmpty()
        assertTrue(message.contains("bad entry name") || message.contains("restricted zip entry name"))

        assertEquals(listOf("QuestEcho"), AddonImporter.install(archive, addonsDir))
        assertEquals("note", File(addonsDir, "QuestEcho/bak专用/note.lua").readText())
        assertTrue(File(addonsDir, "QuestEcho/bak专用/pre-504/QuestEcho.toc").isFile)
        assertTrue(addonsDir.walkTopDown().none { file -> file.name.any { it.code == 0x00D7 || it.code == 0x00D3 } })
    }

    @Test
    fun install_rejectsAUnicodePathThatLeavesTheAddonDirectory() {
        val outside = File(tempFolder.root, "escaped.lua")
        val archive = encodedZip(
            "QuestEcho/QuestEcho.toc" to "toc".toByteArray(),
            "QuestEcho/safe.lua" to "nope".toByteArray(),
            unicode = mapOf("QuestEcho/safe.lua" to "../escaped.lua"),
        )
        assertThrows(IOException::class.java) { AddonImporter.install(archive, addonsDir) }
        assertFalse(outside.exists())
        assertFalse(File(addonsDir, "QuestEcho").exists())

        val backslash = encodedZip(
            "QuestEcho/QuestEcho.toc" to "toc".toByteArray(),
            "QuestEcho/safe.lua" to "nope".toByteArray(),
            unicode = mapOf("QuestEcho/safe.lua" to "..\\..\\escaped.lua"),
        )
        assertThrows(IOException::class.java) { AddonImporter.install(backslash, addonsDir) }
        assertFalse(outside.exists())

        val absolute = encodedZip(
            "QuestEcho/QuestEcho.toc" to "toc".toByteArray(),
            "QuestEcho/safe.lua" to "nope".toByteArray(),
            unicode = mapOf("QuestEcho/safe.lua" to "/tmp/wow-forever-zip-slip-6226.lua"),
        )
        assertThrows(IOException::class.java) { AddonImporter.install(absolute, addonsDir) }
        assertFalse(File("/tmp/wow-forever-zip-slip-6226.lua").exists())
    }

    @Test
    fun install_keepsUtf8FlaggedNames() {
        val file = tempFolder.newFile("utf8${System.nanoTime()}.zip")
        ZipOutputStream(file.outputStream(), Charsets.UTF_8).use { out ->
            listOf("插件/插件.toc", "插件/核心.lua").forEach { name ->
                out.putNextEntry(ZipEntry(name))
                out.write("ok".toByteArray())
                out.closeEntry()
            }
        }

        assertEquals(listOf("插件"), AddonImporter.install(file, addonsDir))
        assertEquals("ok", File(addonsDir, "插件/核心.lua").readText())
    }

    @Test
    fun windowsPathsAndMultipleFlavorManifestsKeepIndependentModules() {
        val installed = AddonImporter.install(zip(
            "archive\\Interface\\AddOns\\RangeDisplay\\RangeDisplay_Mainline.toc",
            "archive\\Interface\\AddOns\\RangeDisplay\\RangeDisplay.toc",
            "archive\\Interface\\AddOns\\RangeDisplay_Options\\RangeDisplay_Options_Forever.toc",
        ), addonsDir)
        assertEquals(listOf("RangeDisplay", "RangeDisplay_Options"), installed)
        assertTrue(File(addonsDir, "RangeDisplay_Options/RangeDisplay_Options_Forever.toc").isFile)
    }

    @Test
    fun failedImportKeepsEveryPreviouslyInstalledModule() {
        val old = File(addonsDir, "First/old.lua").apply { parentFile?.mkdirs(); writeText("old") }
        assertThrows(IOException::class.java) {
            AddonImporter.install(zip("First/First.toc", "Second/Second.toc", "Second/./Second.toc"), addonsDir)
        }
        assertEquals("old", old.readText())
        assertFalse(File(addonsDir, "Second").exists())
    }

    /** GBK filenames, UTF-8 flag clear, Info-ZIP unicode-path extra — the QuestEcho packaging. */
    private fun encodedZip(vararg entries: Pair<String, ByteArray>, unicode: Map<String, String> = emptyMap()): File {
        val file = tempFolder.newFile("encoded${System.nanoTime()}.zip")
        val gbk = Charset.forName("GBK")
        ZipOutputStream(file.outputStream(), gbk).use { out ->
            entries.forEach { (name, data) ->
                val entry = ZipEntry(name)
                val spelled = unicode[name] ?: name
                val crc = CRC32().apply { update(name.toByteArray(gbk)) }
                val encoded = spelled.toByteArray(Charsets.UTF_8)
                val extra = ByteArray(4 + 1 + 4 + encoded.size)
                extra[0] = 0x75
                extra[1] = 0x70
                val payload = 1 + 4 + encoded.size
                extra[2] = (payload and 0xff).toByte()
                extra[3] = (payload shr 8).toByte()
                extra[4] = 1
                val sum = crc.value
                extra[5] = (sum and 0xff).toByte()
                extra[6] = ((sum shr 8) and 0xff).toByte()
                extra[7] = ((sum shr 16) and 0xff).toByte()
                extra[8] = ((sum shr 24) and 0xff).toByte()
                encoded.copyInto(extra, 9)
                entry.extra = extra
                out.putNextEntry(entry)
                out.write(data)
                out.closeEntry()
            }
        }
        return file
    }
}
