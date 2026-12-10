package app.gamenative.utils

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import app.gamenative.BuildConfig
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber

object AppUpdater {
    private const val REPOSITORY = "KarlToon-FFAC/wow-forever-android"
    private const val APK_NAME = "WoW-Forever-Portrait-arm64.apk"
    private val portraitTag = Regex("portrait-vc([0-9]+)")

    internal fun deltaAssetName(fromCode: Int): String = "WoW-Forever-Portrait-arm64.from-vc$fromCode.wfdp"

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }

    data class Release(
        val version: String,
        val name: String,
        val notes: String,
        val downloadUrl: String,
        val sizeBytes: Long,
        val deltaDownloadUrl: String? = null,
        val deltaSizeBytes: Long = 0L,
    ) {
        val hasDelta: Boolean
            get() = deltaDownloadUrl != null && deltaSizeBytes > 0L && (sizeBytes <= 0L || deltaSizeBytes < sizeBytes)
        val effectiveSizeBytes: Long
            get() = if (hasDelta) deltaSizeBytes else sizeBytes
    }

    data class Upstream(val head: String, val missingCommits: Int) {
        val notice: String?
            get() = if (missingCommits > 0) "上游仓库有更新，竖屏分支待同步（${missingCommits} 个提交）" else null
    }

    data class RepositoryUpdates(val release: Release? = null, val upstream: Upstream? = null)

    private val checkClient by lazy { Net.http.newBuilder().callTimeout(6, TimeUnit.SECONDS).build() }
    private val checkLock = Mutex()
    private var lastUpdates = RepositoryUpdates()
    private var lastCheck: Long? = null

    internal fun parseUpstream(json: String): Upstream? = runCatching {
        val comparison = JSONObject(json)
        val head = comparison.getJSONObject("base_commit").getString("sha")
        val behind = comparison.getInt("behind_by")
        require(head.matches(Regex("[0-9a-f]{40}")) && behind >= 0)
        Upstream(head, behind)
    }.getOrNull()

    private suspend fun checkUpstream(): Upstream? = withContext(Dispatchers.IO) {
        // With upstream as base, behind_by counts upstream commits missing from the portrait branch.
        val request = Request.Builder()
            .url("https://api.github.com/repos/$REPOSITORY/compare/hyylanlian:main...feat%2Fportrait-handheld?per_page=1")
            .header("User-Agent", "WoW-Forever-Portrait")
            .build()
        try {
            checkClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string()?.let(::parseUpstream) else null
            }
        } catch (e: java.io.IOException) {
            Timber.w(e, "Upstream check failed")
            null
        }
    }

    suspend fun repositoryUpdates(refresh: Boolean = false): RepositoryUpdates = checkLock.withLock {
        val now = SystemClock.elapsedRealtime()
        if (!refresh && lastCheck?.let { now - it < 10 * 60_000L } == true) return@withLock lastUpdates
        coroutineScope {
            val upstream = async { checkUpstream() }
            val release = check()
            lastUpdates = RepositoryUpdates(release, upstream.await() ?: lastUpdates.upstream)
            lastCheck = now
            lastUpdates
        }
    }

    private fun versionCode(tag: String) = portraitTag.matchEntire(tag)?.groupValues?.get(1)?.toIntOrNull()

    fun isNewer(tag: String, currentCode: Int = BuildConfig.VERSION_CODE): Boolean {
        val code = versionCode(tag) ?: return false
        return code > currentCode
    }

    fun parseRelease(
        jsonString: String,
        currentCode: Int = BuildConfig.VERSION_CODE,
        minCode: Int = currentCode,
    ): Release? = runCatching {
        val json = JSONObject(jsonString)
        val tag = json.optString("tag_name")
        if (json.optBoolean("draft") || !isNewer(tag, minCode)) return null

        val assets = json.optJSONArray("assets") ?: return null
        val expectedApkUrl = "https://github.com/$REPOSITORY/releases/download/$tag/$APK_NAME"
        val deltaName = deltaAssetName(currentCode)
        val expectedDeltaUrl = "https://github.com/$REPOSITORY/releases/download/$tag/$deltaName"
        var apkUrl: String? = null
        var apkSize = 0L
        var deltaUrl: String? = null
        var deltaSize = 0L
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (name == APK_NAME && url == expectedApkUrl) {
                apkUrl = url
                apkSize = asset.optLong("size", 0L)
            } else if (name == deltaName && url == expectedDeltaUrl) {
                deltaUrl = url
                deltaSize = asset.optLong("size", 0L)
            }
        }
        val finalApkUrl = apkUrl ?: return null
        Release(
            version = tag.trimStart('v', 'V'),
            name = json.optString("name", tag),
            notes = json.optString("body"),
            downloadUrl = finalApkUrl,
            sizeBytes = apkSize,
            deltaDownloadUrl = deltaUrl,
            deltaSizeBytes = deltaSize,
        )
    }.getOrNull()

    suspend fun check(currentCode: Int = BuildConfig.VERSION_CODE): Release? = withContext(Dispatchers.IO) {
        runCatching {
            var page = 1
            var newest: Release? = null
            var bestCode = currentCode
            do {
                val request = Request.Builder()
                    .url("https://api.github.com/repos/$REPOSITORY/releases?per_page=100&page=$page")
                    .header("User-Agent", "WoW-Forever-Portrait")
                    .header("Accept", "application/vnd.github+json")
                    .build()
                val hasNext = checkClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext newest
                    val releases = JSONArray(response.body?.string() ?: return@withContext newest)
                    for (i in 0 until releases.length()) {
                        val release = parseRelease(releases.getJSONObject(i).toString(), currentCode, bestCode) ?: continue
                        newest = release
                        bestCode = versionCode(release.version)!!
                    }
                    response.header("Link").orEmpty().contains("rel=\"next\"")
                }
                page++
            } while (hasNext)
            newest
        }.getOrElse {
            Timber.w(it, "AppUpdater check failed")
            null
        }
    }

    suspend fun download(
        context: Context,
        release: Release,
        onProgress: (Float) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val dest = File(dir, "WoW-Forever-${release.version}.apk")
        if (dest.exists() && dest.length() == release.sizeBytes && release.sizeBytes > 0) {
            onProgress(1f)
            return@withContext dest
        }
        val deltaUrl = release.deltaDownloadUrl
        val baseApk = runCatching { context.applicationInfo?.sourceDir?.let(::File) }.getOrNull()
        if (release.hasDelta && deltaUrl != null && baseApk != null && baseApk.isFile) {
            val patchFile = File(dir, "WoW-Forever-${release.version}.wfdp")
            try {
                Net.fetchFile(deltaUrl, patchFile) { p -> onProgress(p * 0.85f) }
                AppDeltaPatcher.apply(baseApk, patchFile, dest) { p -> onProgress(0.85f + p * 0.15f) }
                patchFile.delete()
                return@withContext dest
            } catch (e: Exception) {
                Timber.w(e, "Incremental update failed, falling back to full APK")
                patchFile.delete()
                dest.delete()
            }
        }
        Net.fetchFile(release.downloadUrl, dest, onProgress)
        dest
    }

    fun canInstall(context: Context): Boolean = runCatching {
        context.packageManager.canRequestPackageInstalls()
    }.getOrElse {
        Timber.w(it, "canRequestPackageInstalls check failed")
        false
    }

    fun openInstallPermissionSettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            )
        }.onFailure {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_SECURITY_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    },
                )
            }
        }
    }

    fun install(context: Context, apkFile: File) {
        if (!canInstall(context)) {
            openInstallPermissionSettings(context)
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
