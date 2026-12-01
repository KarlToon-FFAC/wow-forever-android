package app.gamenative.ui.screen.wow

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WowFrameGenerationImportTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun failedReplacementPreservesPreviouslyImportedFile() {
        val target = File(folder.root, "Lossless.dll")
        target.writeText("first")
        val error = runCatching {
            installLsfgDll("invalid".byteInputStream(), target) { _, probe ->
                probe.writeText("partial")
                false
            }
        }.exceptionOrNull()
        check(error is IllegalArgumentException)
        assertEquals("first", target.readText())
        assertEquals(listOf(target.name), folder.root.list()?.toList())
    }

    @Test fun successfulReplacementInstallsExactCandidateAndRemovesTemporaryFiles() {
        val target = File(folder.root, "Lossless.dll")
        target.writeText("old")
        val candidate = byteArrayOf(7, 0, 1)
        installLsfgDll(candidate.inputStream(), target) { dll, _ -> dll.readBytes().contentEquals(candidate) }
        assertArrayEquals(candidate, target.readBytes())
        assertEquals(listOf(target.name), folder.root.list()?.toList())
    }
}
