package app.gamenative.ui.screen.wow.auth

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class WhpGuestRootTest {
    @get:Rule val temp = TemporaryFolder()

    private fun pack(vararg entries: Pair<String, String>, link: Pair<String, String>? = null): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZstdCompressorOutputStream(bytes).use { compressed ->
            TarArchiveOutputStream(compressed).use { tar ->
                for ((name, value) in entries) {
                    val data = value.toByteArray()
                    val entry = TarArchiveEntry(name)
                    entry.size = data.size.toLong()
                    entry.mode = 493
                    tar.putArchiveEntry(entry)
                    tar.write(data)
                    tar.closeArchiveEntry()
                }
                if (link != null) {
                    val entry = TarArchiveEntry(link.first, TarConstants.LF_SYMLINK)
                    entry.linkName = link.second
                    tar.putArchiveEntry(entry)
                    tar.closeArchiveEntry()
                }
            }
        }
        return bytes.toByteArray()
    }

    @Test fun extractsRegularFilesAndRelativeLinks() {
        val dest = temp.newFolder("guest")
        val bytes = pack("usr/lib/lib.so" to "contents", link = "usr/lib/alias.so" to "lib.so")
        WhpGuestRoot.extract(bytes.inputStream(), dest)
        assertEquals("contents", File(dest, "usr/lib/alias.so").readText())
        assertTrue(Files.isSymbolicLink(File(dest, "usr/lib/alias.so").toPath()))
        assertTrue(File(dest, "usr/lib/lib.so").canExecute())
    }

    @Test fun rejectsTraversalAndAbsoluteLinks() {
        val dest = temp.newFolder("traversal")
        assertThrows(IllegalArgumentException::class.java) {
            WhpGuestRoot.extract(pack("../outside" to "bad").inputStream(), dest)
        }
        assertFalse(File(temp.root, "outside").exists())
        val linkDest = temp.newFolder("link")
        assertThrows(IllegalStateException::class.java) {
            WhpGuestRoot.extract(pack(link = "alias" to "/data").inputStream(), linkDest)
        }
        assertFalse(Files.isSymbolicLink(File(linkDest, "alias").toPath()))
    }
}
