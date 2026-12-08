package app.gamenative.ui.screen.wow.auth
import org.junit.Assert.*
import org.junit.Test
class WhpSessionLogTest {
    @Test fun sharedOutputNeverIncludesRawSecrets() {
        val line = "err:module:import_dll Library abc.dll failed to load https://example.org/token/SECRET user@example.org c0000135"
        val summary = WhpSessionLog.summarize(line)!!
        assertTrue(summary.contains("err:module:import_dll"))
        assertTrue(summary.contains("abc.dll"))
        assertTrue(summary.contains("c0000135"))
        assertFalse(summary.contains("SECRET"))
        assertFalse(summary.contains("example.org"))
    }
    @Test fun ordinaryOutputIsNotExported() {
        assertNull(WhpSessionLog.summarize("account ticket=SECRET"))
    }
}
