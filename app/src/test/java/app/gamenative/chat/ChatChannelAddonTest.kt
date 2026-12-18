package app.gamenative.chat

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatChannelAddonTest {
    @Test fun install_writesFilesRemovesStaleAndReenablesDisabledToc() {
        val addons = Files.createTempDirectory("chat-addon-test").toFile()
        try {
            val dir = File(addons, ChatChannelAddon.FOLDER).apply { mkdirs() }
            File(dir, "stale.lua").writeText("old")
            File(dir, "WFP_ChatChannels.toc.disabled").writeText("disabled")

            val files = mapOf(
                "WFP_ChatChannels.toc" to "## Title: Test\n".toByteArray(),
                "ChatChannels.lua" to "local x = 1\n".toByteArray(),
                "README.txt" to "readme\n".toByteArray(),
            )
            val installed = ChatChannelAddon.install(addons, files)
            assertEquals(dir.canonicalPath, installed.canonicalPath)
            assertTrue(File(dir, "WFP_ChatChannels.toc").isFile)
            assertTrue(File(dir, "ChatChannels.lua").isFile)
            assertTrue(File(dir, "README.txt").isFile)
            assertFalse(File(dir, "stale.lua").exists())
            assertFalse(File(dir, "WFP_ChatChannels.toc.disabled").exists())
        } finally {
            addons.deleteRecursively()
        }
    }
}
