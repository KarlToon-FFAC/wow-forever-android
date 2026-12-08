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
    @Test fun versionProbeReportsMissingNativeLibraryWithoutPathOrToken() {
        val line = "CANNOT LINK EXECUTABLE /data/user/0/private/wine: library libmissing.so not found secret=https://example.org/token"
        val safe = WhpSessionLog.versionDiagnostic(line)!!
        assertTrue(safe.contains("cannot link executable"))
        assertTrue(safe.contains("libmissing.so"))
        assertFalse(safe.contains("/data/user"))
        assertFalse(safe.contains("example.org"))
    }
    @Test fun whpDefaultsToUpstreamSoftwareBnetWithoutChangingNormalApp() {
        assertEquals(OfficialBnetUiProfile.LEGACY, OfficialBnetUiProfile.fromId(null, true))
        assertEquals(OfficialBnetUiProfile.X11_DEFAULT, OfficialBnetUiProfile.fromId(null))
        assertEquals(OfficialBnetUiProfile.GPU, OfficialBnetUiProfile.fromId(OfficialBnetUiProfile.GPU.id, true))
        assertFalse(OfficialBnetUiProfile.LEGACY.gpu)
        assertFalse(OfficialBnetUiProfile.LEGACY.clientSideGraphics)
        assertTrue(OfficialBnetUiProfile.LEGACY.flags.contains("--disable-gpu"))
    }
    @Test fun ordinaryOutputIsNotExported() {
        assertNull(WhpSessionLog.summarize("account ticket=SECRET"))
    }
}
