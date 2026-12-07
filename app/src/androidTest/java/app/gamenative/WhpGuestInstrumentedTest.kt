package app.gamenative

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gamenative.ui.screen.wow.auth.WhpGuestRoot
import app.gamenative.ui.screen.wow.auth.WhpGuestProcess
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@RunWith(AndroidJUnit4::class)
class WhpGuestInstrumentedTest {
    @Test fun privatePrefixCommand() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("whpGuestProbe") == "1")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("app.wowforever.portrait.whpprobe", context.packageName)
        val token = args.getString("whpProbeToken") ?: error("Missing guest input token")
        require(Regex("[0-9a-f]{32}").matches(token))
        val bundle = File(context.filesDir, "whp-probe-input-$token")
        val port = File(context.filesDir, "whp-runtime-port")
        check(!Files.isSymbolicLink(port.toPath()) && (port.isDirectory || port.mkdirs()))
        val official = WhpGuestRoot.install(port, bundle, WhpGuestRoot.Mode.OFFICIAL)
        val browser = WhpGuestRoot.install(port, bundle, WhpGuestRoot.Mode.BROWSER)
        assertEquals(official.wine, browser.wine)
        assertNotEquals(official.prefix.canonicalPath, browser.prefix.canonicalPath)
        val (result, cleanup) = WhpGuestProcess.smoke(official)
        val passed = WhpGuestProcess.passed(result, cleanup)
        val report = JSONObject().put("passed", passed).put("exitCode", result.exitCode ?: JSONObject.NULL)
            .put("timeout", result.timeout).put("output", result.output)
            .put("cleanupExitCode", cleanup.exitCode ?: JSONObject.NULL).put("cleanupTimeout", cleanup.timeout)
            .put("separatePrefixes", true)
        val tmp = Files.createTempFile(port.toPath(), ".report-", ".json").toFile()
        tmp.writeText(report.toString(2))
        Files.move(tmp.toPath(), File(port, "last-guest-result.json").toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        assertTrue("WHP guest command failed: $report", passed)
    }
}
