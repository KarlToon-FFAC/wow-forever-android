package app.gamenative.ui.screen.wow

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GameConfigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun configWtf(root: File) = File(root, "${WowClientDownloader.FLAVOR_DIR}/WTF/Config.wtf")

    private fun portals(root: File) = configWtf(root).readLines().filter { it.startsWith("SET portal ") }

    private fun install(branch: String, config: String? = null): File {
        val root = tempFolder.newFolder()
        File(root, WowClientDownloader.BUILD_INFO).writeText(
            "Branch!STRING:0|Product!STRING:0\n$branch|${WowClientDownloader.TARGET_PRODUCT}\n",
        )
        config?.let { configWtf(root).apply { parentFile?.mkdirs() }.writeText(it) }
        return root
    }

    @Test
    fun noRegionPicked_newConfig_usesInstallRegion() {
        val root = install("eu")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun noRegionPicked_keepsExistingPortal() {
        val root = install("us", "SET portal \"EU\"\n")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun pickedRegion_replacesExistingPortal() {
        val root = install("us", "SET portal \"US\"\nSET gxApi \"D3D11\"\n")
        ensureGameConfig(root, "1920x1080", GameRegion.EU)
        assertEquals(listOf("SET portal \"EU\""), portals(root))
    }

    @Test
    fun resolution_alwaysMatchesContainer() {
        val root = install("us", "SET gxFullscreenResolution \"1280x720\"\nSET gxWindowedResolution \"953x720\"\n")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(
            listOf("SET gxFullscreenResolution \"1920x1080\"", "SET gxWindowedResolution \"1920x1080\""),
            configWtf(root).readLines().filter { it.contains("Resolution ") },
        )
    }

    @Test
    fun movingTheSameGameDirectoryToAnotherDisplayUpdatesBothResolutions() {
        val root = install("us")
        ensureGameConfig(root, checkNotNull(portraitScreenSize(1116, 2480)), null)
        ensureGameConfig(root, checkNotNull(portraitScreenSize(1080, 2340)), null)
        assertEquals(
            listOf("SET gxFullscreenResolution \"1088x1060\"", "SET gxWindowedResolution \"1088x1060\""),
            configWtf(root).readLines().filter { it.startsWith("SET gxFullscreenResolution ") || it.startsWith("SET gxWindowedResolution ") },
        )
    }

    @Test
    fun staleDuplicateResolutionIsRemovedAfterModeSwitch() {
        val root = install("us")
        ensureGameConfig(root, "1440x1440", null)
        configWtf(root).appendText("SET gxWindowedResolution \"960x960\"\n")
        ensureGameConfig(root, "1440x1440", null)
        assertEquals(listOf("SET gxWindowedResolution \"1440x1440\""),
            configWtf(root).readLines().filter { it.startsWith("SET gxWindowedResolution ") })
    }

    private fun languages(root: File) =
        configWtf(root).readLines().filter { it.contains("Locale ") }

    @Test
    fun cnRegion_newConfig_usesChineseLanguageAndPortal() {
        val root = install("cn")
        ensureGameConfig(root, "1920x1080", GameRegion.CN)
        assertEquals(listOf("SET portal \"CN\""), portals(root))
        assertEquals(listOf("SET textLocale \"zhCN\"", "SET audioLocale \"zhCN\""), languages(root))
    }

    @Test
    fun cnInstallWithoutPickedRegion_newConfig_usesChineseLanguage() {
        val root = install("cn")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET textLocale \"zhCN\"", "SET audioLocale \"zhCN\""), languages(root))
    }

    @Test
    fun cnRegion_replacesAnEnglishConfig() {
        val root = install("us", "SET textLocale \"enUS\"\nSET audioLocale \"enUS\"\n")
        ensureGameConfig(root, "1920x1080", GameRegion.CN)
        assertEquals(listOf("SET textLocale \"zhCN\"", "SET audioLocale \"zhCN\""), languages(root))
    }

    @Test
    fun taiwanLoginPortal_isKR() {
        val root = install("tw", "SET portal \"US\"\n")
        ensureGameConfig(root, "1920x1080", GameRegion.TW)
        assertEquals(listOf("SET portal \"KR\""), portals(root))
    }

    @Test
    fun taiwanLegacyPortal_rewrittenToKRWhenNoRegionPicked() {
        val root = install("us", "SET portal \"TW\"\n")
        ensureGameConfig(root, "1920x1080", null)
        assertEquals(listOf("SET portal \"KR\""), portals(root))
    }

    @Test
    fun chinaPortal_staysCN() {
        val root = install("cn", "SET portal \"US\"\n")
        ensureGameConfig(root, "1920x1080", GameRegion.CN)
        assertEquals(listOf("SET portal \"CN\""), portals(root))
    }

    @Test
    fun portalFor_matchesRegionPortal() {
        assertEquals("KR", GameRegion.TW.portal)
        assertEquals("CN", GameRegion.CN.portal)
        assertEquals("US", GameRegion.US.portal)
        assertEquals("KR", portalFor(GameRegion.TW, install("tw")))
        assertEquals("CN", portalFor(GameRegion.CN, install("cn")))
    }

}
