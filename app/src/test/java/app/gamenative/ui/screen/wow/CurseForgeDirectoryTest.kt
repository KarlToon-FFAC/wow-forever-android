package app.gamenative.ui.screen.wow

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class CurseForgeDirectoryTest {
    private val catalogue = """
        {"version":8,"entries":[
        {"source":"curse","id":"1829651","name":"Target Arrow","slug":"target-arrow","url":"https://www.curseforge.com/wow/addons/target-arrow","game_flavours":["forever_classic"]},
        {"source":"github","id":"1","name":"Target Arrow","slug":"someone/repo","url":"https://github.com/someone/repo"},
        {"source":"curse","id":"1717727","name":"Target Arrow Forever","slug":"target-arrow-forever","url":"https://www.curseforge.com/wow/addons/target-arrow-forever"}
        ]}
    """.trimIndent()

    @Test fun independentDirectoryRecognizesPunctuationAndKeepsDistinctProjects() {
        val entries = CurseForgeDirectory.parseCatalogue(catalogue)
        for (query in listOf("target-arrow", "Target Arrow", "targetarrow")) {
            assertEquals(listOf(1829651L, 1717727L), CurseForgeDirectory.pageOf(entries, query, 1).items.map { it.id })
        }
        assertEquals(listOf("Forever"), entries.first().flavors)
        assertThrows(IOException::class.java) { CurseForgeDirectory.parseCatalogue("{}") }
    }

    @Test fun directoryPaginatesWithoutRepeatingPageOne() {
        val items = (1L..23L).map { CurseForgeSource.IndexEntry(it, "addon-$it", "Addon $it", "") }
        val first = CurseForgeDirectory.pageOf(items, "addon", 1)
        val next = CurseForgeDirectory.pageOf(items, "addon", 2)
        assertEquals(2, first.pages)
        assertEquals(items, first.items + next.items)
    }

    @Test fun fileMirrorPreservesOtherFlavoursAndExactOlderFiles() {
        val json = """{"game":"wow","type":"Addons","id":31,"title":"Test","files":[
            {"id":7,"name":"old.zip","versions":["1.60.1"]},
            {"id":9,"name":"current.zip","versions":["1.60.1"],"type":"release"},
            {"id":10,"name":"other.zip","versions":["12.1.5"]}]}"""
        val mirror = CurseForgeSource.parseMirror(json, "1.60.1")!!
        assertEquals(listOf(10L, 9L, 7L), mirror.files.map { it.id })
        assertEquals(9L, mirror.project.file?.id)
        assertNull(CurseForgeSource.parseMirror(json.replace("\"wow\"", "\"minecraft\""), "1.60.1"))
    }
}
