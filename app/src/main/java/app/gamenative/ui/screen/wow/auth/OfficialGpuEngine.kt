package app.gamenative.ui.screen.wow.auth

import android.content.Context
import com.winlator.contents.ContentProfile
import com.winlator.contents.ContentsManager
import com.winlator.core.TarCompressorUtils
import java.io.File
import org.json.JSONObject

/** One pinned D3D11 package used by both opt-in experimental login paths. */
internal object OfficialGpuEngine {
    const val VERSION = "2.7.1-wfp-arm64x"
    const val ENTRY = "dxvk-$VERSION-1"
    private const val ASSET = "bundled_components/shared-arm64x-dxvk.wcp"

    private fun directory(context: Context) =
        File(ContentsManager.getContentTypeDir(context, ContentProfile.ContentType.CONTENT_TYPE_DXVK), VERSION)

    private fun checkFiles(dir: File, windowsDir: File? = null) {
        val rows = JSONObject(File(dir, "verified-files.json").readText()).getJSONArray("files")
        check(rows.length() >= 4)
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val relative = row.getString("path")
            check(Regex("(system32|syswow64)/[a-z0-9_]+\\.dll").matches(relative))
            val file = File(windowsDir ?: dir, relative)
            check(file.isFile && OfficialBnetFex.sha(file) == row.getString("sha256")) {
                "ARM64X DXVK 文件校验失败：$relative"
            }
        }
    }

    @Synchronized
    fun ensure(context: Context) {
        val target = directory(context)
        if (!File(target, "verified-files.json").isFile || !File(target, "profile.json").isFile) {
            val staging = File(target.parentFile, "$VERSION.staging")
            if (staging.exists()) check(staging.deleteRecursively()) {
                "无法清理 ARM64X DXVK 临时目录：${staging.absolutePath}"
            }
            check(staging.mkdirs()) { "无法创建 ARM64X DXVK 临时目录：${staging.absolutePath}" }
            // Defense in depth: the bundled tar also contains these directory entries,
            // but pre-create both DLL roots because the generic extractor does not mkdir parents.
            check(File(staging, "system32").mkdirs()) { "无法创建 DXVK system32 目录" }
            check(File(staging, "syswow64").mkdirs()) { "无法创建 DXVK syswow64 目录" }
            try {
                check(TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, ASSET, staging)) {
                    "ARM64X DXVK 资源包解压失败：${ASSET}（检查压缩包目录条目及存储空间）"
                }
                checkFiles(staging)
                if (target.exists()) check(target.deleteRecursively()) {
                    "无法替换不完整的 ARM64X DXVK 目录：${target.absolutePath}"
                }
                check(staging.renameTo(target)) {
                    "无法发布 ARM64X DXVK 目录：${target.absolutePath}"
                }
            } finally {
                if (staging.exists()) staging.deleteRecursively()
            }
        }
        checkFiles(target)
        val manager = ContentsManager(context)
        manager.syncContents()
        checkNotNull(manager.getProfileByEntryName(ENTRY)) { "ARM64X DXVK profile not discovered" }
    }

    fun verifyApplied(context: Context, windowsDir: File) = checkFiles(directory(context), windowsDir)
}
