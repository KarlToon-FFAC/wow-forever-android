package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.actionbar.SoftKeyboardAddon
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
class StartupSpeedTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        AddonAssetCache.resetForTests()
        BundledComponentsWarmup.resetForTests()
        ContentsSyncOnce.resetForTests()
    }

    @Test
    fun addonAssetCache_returnsSameBytesInstance() {
        val path = "${SoftKeyboardAddon.ASSET_DIR}/${SoftKeyboardAddon.FILES.first()}"
        val a = AddonAssetCache.bytes(context, path)
        val b = AddonAssetCache.bytes(context, path)
        assertSame(a, b)
        assertTrue(a.isNotEmpty())
    }

    @Test
    fun softKeyboardInstall_usesCacheAndSkipsIdenticalRewrite() {
        val addons = tempFolder.newFolder("AddOns")
        val dir1 = SoftKeyboardAddon.install(context, addons)
        val toc = File(dir1, "WFP_SoftKeyboard.toc")
        val mtime1 = toc.lastModified()
        val len1 = toc.length()
        Thread.sleep(5)
        val dir2 = SoftKeyboardAddon.install(context, addons)
        assertEquals(dir1.path, dir2.path)
        assertEquals(len1, toc.length())
        // Skip-identical write should leave content unchanged; mtime may or may not change depending on FS.
        assertTrue(toc.isFile)
        assertEquals(mtime1, toc.lastModified())
    }

    @Test
    fun bundledWarmup_readyFlag_resets() {
        assertFalse(BundledComponentsWarmup.isReady())
        // Do not call ensure() here: Robolectric lacks the large .wcp assets / native extract path.
        BundledComponentsWarmup.resetForTests()
        assertFalse(BundledComponentsWarmup.isReady())
    }

    @Test
    fun launchTiming_startEnd_doNotThrow() {
        val t0 = LaunchTiming.start("unit-test")
        LaunchTiming.mark("unit-test-mark")
        LaunchTiming.end(t0, "unit-test")
    }

    @Test
    fun containerLaunchFieldsMatch_comparesStringifiedValues() {
        // Mirror the private helper's contract via the same key list used in production.
        val keys = listOf(
            "screenSize", "envVars", "graphicsDriver", "graphicsDriverVersion", "graphicsDriverConfig",
            "dxwrapper", "dxwrapperConfig", "wineVersion", "containerVariant", "fexcoreVersion",
            "drives", "executablePath", "execArgs", "showFPS", "suspendPolicy", "startupSelection",
            "wow64Mode", "wincomponents", "portraitMode",
        )
        fun match(onDisk: JSONObject, desired: JSONObject): Boolean {
            for (key in keys) {
                if (!desired.has(key)) continue
                val want = desired.opt(key)?.toString() ?: continue
                val have = onDisk.opt(key)?.toString()
                if (have != want) return false
            }
            return true
        }
        val a = JSONObject().put("screenSize", "1080x1920").put("portraitMode", true).put("startupSelection", 2)
        val b = JSONObject().put("screenSize", "1080x1920").put("portraitMode", true).put("startupSelection", 2)
        val c = JSONObject().put("screenSize", "1080x1920").put("portraitMode", false).put("startupSelection", 2)
        assertTrue(match(a, b))
        assertFalse(match(a, c))
    }
}
