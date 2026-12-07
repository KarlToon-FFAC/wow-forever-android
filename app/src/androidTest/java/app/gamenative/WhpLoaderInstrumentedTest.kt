package app.gamenative

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gamenative.ui.screen.wow.auth.WhpLoaderProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

@RunWith(AndroidJUnit4::class)
class WhpLoaderInstrumentedTest {
    @Test fun exactRuntimeVersion() {
        val args = InstrumentationRegistry.getArguments()
        // Opt-in only: ordinary instrumentation runs do not start any Wine process.
        assumeTrue(args.getString("whpLoaderProbe") == "1")
        val inst = InstrumentationRegistry.getInstrumentation()
        val context = inst.targetContext
        assertEquals("Probe must use the separate diagnostic package",
            "app.wowforever.portrait.whpprobe", context.packageName)
        val token = args.getString("whpProbeToken") ?: error("Missing private probe input token")
        require(Regex("[0-9a-f]{32}").matches(token))
        val root = File(context.filesDir, "whp-probe-input-$token")
        check(Files.isDirectory(root.toPath(), LinkOption.NOFOLLOW_LINKS))
        fun input(path: String): File {
            require(path == "manifest.json" || WhpLoaderProbe.validPath(path))
            var file = root
            for (part in path.split('/')) {
                file = File(file, part)
                check(!Files.isSymbolicLink(file.toPath()))
            }
            check(file.canonicalPath.startsWith(root.canonicalPath + File.separator))
            check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS))
            return file
        }
        val raw = input("manifest.json").readText()
        val result = WhpLoaderProbe.run(context, raw) { input(it).inputStream() }
        assertTrue("WHP loader: exit=${result.exitCode}, timeout=${result.timedOut}, output=${result.output}", result.passed)
    }
}
