package app.gamenative

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.gamenative.ui.screen.wow.auth.WhpLoaderProbe
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WhpLoaderInstrumentedTest {
    @Test fun exactRuntimeVersion() {
        val args = InstrumentationRegistry.getArguments()
        // Opt-in only: ordinary instrumentation runs do not start any Wine process.
        assumeTrue(args.getString("whpLoaderProbe") == "1")
        val inst = InstrumentationRegistry.getInstrumentation()
        val assets = inst.context.assets
        val raw = assets.open("whp-probe/manifest.json").bufferedReader().use { it.readText() }
        val result = WhpLoaderProbe.run(inst.targetContext, raw) { assets.open("whp-probe/$it") }
        assertTrue("WHP loader: exit=${result.exitCode}, timeout=${result.timedOut}, output=${result.output}", result.passed)
    }
}
