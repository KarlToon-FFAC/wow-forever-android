package app.gamenative.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdaterTest {

    @Test
    fun upstreamNoticeDependsOnlyOnCommitsMissingFromPortrait() {
        val sha = "a".repeat(40)
        fun comparison(behind: Int) =
            """{"base_commit":{"sha":"$sha"},"behind_by":$behind,"ahead_by":19}"""
        assertNull(AppUpdater.parseUpstream(comparison(0))?.notice)
        assertEquals(AppUpdater.Upstream(sha, 2), AppUpdater.parseUpstream(comparison(2)))
        assertNotNull(AppUpdater.parseUpstream(comparison(2))?.notice)
        assertNull(AppUpdater.parseRelease(comparison(2), 1010))
        assertNull(AppUpdater.parseUpstream("""{"message":"API rate limit exceeded"}"""))
    }


    @Test
    fun isNewer_tagWithHigherVersionCode_returnsTrue() {
        assertTrue(AppUpdater.isNewer("portrait-vc333", 332))
    }

    @Test
    fun isNewer_sameVersionCode_returnsFalse() {
        org.junit.Assert.assertFalse(AppUpdater.isNewer("portrait-vc332", 332))
    }

    @Test
    fun isNewer_lowerVersionCode_returnsFalse() {
        org.junit.Assert.assertFalse(AppUpdater.isNewer("portrait-vc331", 332))
    }

    @Test
    fun isNewer_tagWithoutVersionCode_returnsFalse() {
        // Older tags (no -vc suffix) are never offered as updates.
        org.junit.Assert.assertFalse(AppUpdater.isNewer("v2.4.5", 300))
        org.junit.Assert.assertFalse(AppUpdater.isNewer("build-84-1", 300))
    }

    @Test
    fun parseRelease_newBuildWithApk_parsesSuccessfully() {
        val json = """
            {
                "tag_name": "portrait-vc333",
                "name": "WoW Forever build 85",
                "body": "Bug fixes and improvements",
                "assets": [
                    {
                        "name": "WoW-Forever-Portrait-arm64.apk",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc333/WoW-Forever-Portrait-arm64.apk",
                        "size": 160000000
                    }
                ]
            }
        """.trimIndent()

        val release = AppUpdater.parseRelease(json, 332)

        assertNull(AppUpdater.parseRelease(json.replace("portrait-vc333", "build-85-1-vc333"), 332))
        assertNull(AppUpdater.parseRelease(json.replace("KarlToon-FFAC", "hyylanlian"), 332))
        assertNull(AppUpdater.parseRelease(json.replace("WoW-Forever-Portrait-arm64.apk", "WoW-Forever.apk"), 332))
        assertNotNull(release)
        assertEquals("portrait-vc333", release?.version)
        assertEquals("WoW Forever build 85", release?.name)
        assertEquals("Bug fixes and improvements", release?.notes)
        assertEquals("https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc333/WoW-Forever-Portrait-arm64.apk", release?.downloadUrl)
        assertEquals(160000000L, release?.sizeBytes)
    }

    @Test
    fun parseRelease_sameOrOlderBuild_returnsNull() {
        val json = """
            {
                "tag_name": "portrait-vc332",
                "name": "WoW Forever build 84",
                "body": "Existing release",
                "assets": [
                    {
                        "name": "WoW-Forever-Portrait-arm64.apk",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc332/WoW-Forever-Portrait-arm64.apk",
                        "size": 160000000
                    }
                ]
            }
        """.trimIndent()

        assertNull(AppUpdater.parseRelease(json, 332))
    }

    @Test
    fun parseRelease_noApkAsset_returnsNull() {
        val json = """
            {
                "tag_name": "portrait-vc333",
                "name": "WoW Forever build 85",
                "body": "Source only release",
                "assets": [
                    {
                        "name": "source.tar.gz",
                        "browser_download_url": "https://example.com/source.tar.gz",
                        "size": 5000
                    }
                ]
            }
        """.trimIndent()

        assertNull(AppUpdater.parseRelease(json, 332))
    }

    @Test
    fun parseRelease_invalidJson_returnsNull() {
        assertNull(AppUpdater.parseRelease("not-json", 332))
    }

    @Test
    fun parseRelease_matchingDeltaAsset_exposesDeltaInfo() {
        val json = """
            {
                "tag_name": "portrait-vc335",
                "name": "WoW Forever build 87",
                "body": "Incremental update support",
                "assets": [
                    {
                        "name": "WoW-Forever-Portrait-arm64.apk",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.apk",
                        "size": 250000000
                    },
                    {
                        "name": "WoW-Forever-Portrait-arm64.from-vc332.wfdp",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.from-vc332.wfdp",
                        "size": 4500000
                    }
                ]
            }
        """.trimIndent()

        val release = AppUpdater.parseRelease(json, currentCode = 332, minCode = 334)
        assertNotNull(release)
        assertTrue(release!!.hasDelta)
        assertEquals(
            "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.from-vc332.wfdp",
            release.deltaDownloadUrl,
        )
        assertEquals(4500000L, release.deltaSizeBytes)
        assertEquals(4500000L, release.effectiveSizeBytes)
    }

    @Test
    fun parseRelease_wrongBaseOrRepoDeltaAsset_fallsBackToFullApk() {
        val json = """
            {
                "tag_name": "portrait-vc335",
                "name": "WoW Forever build 87",
                "body": "Incremental update support",
                "assets": [
                    {
                        "name": "WoW-Forever-Portrait-arm64.apk",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.apk",
                        "size": 250000000
                    },
                    {
                        "name": "WoW-Forever-Portrait-arm64.from-vc331.wfdp",
                        "browser_download_url": "https://github.com/KarlToon-FFAC/wow-forever-android/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.from-vc331.wfdp",
                        "size": 4500000
                    },
                    {
                        "name": "WoW-Forever-Portrait-arm64.from-vc332.wfdp",
                        "browser_download_url": "https://github.com/evil/repo/releases/download/portrait-vc335/WoW-Forever-Portrait-arm64.from-vc332.wfdp",
                        "size": 4500000
                    }
                ]
            }
        """.trimIndent()

        val release = AppUpdater.parseRelease(json, currentCode = 332)
        assertNotNull(release)
        org.junit.Assert.assertFalse(release!!.hasDelta)
        assertNull(release.deltaDownloadUrl)
        assertEquals(250000000L, release.effectiveSizeBytes)
    }
}
