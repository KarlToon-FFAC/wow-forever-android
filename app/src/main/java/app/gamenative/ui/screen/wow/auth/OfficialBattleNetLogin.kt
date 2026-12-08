package app.gamenative.ui.screen.wow.auth

import android.content.Context
import app.gamenative.ui.screen.wow.GameRegion
import app.gamenative.ui.screen.wow.OFFICIAL_CONTAINER_ID
import app.gamenative.ui.screen.wow.SHARED_ENGINE_BROWSER_ID
import com.winlator.xenvironment.ImageFs
import app.gamenative.ui.screen.wow.WowClientDownloader
import app.gamenative.utils.SharedCache
import com.winlator.container.Container
import com.winlator.core.TarCompressorUtils
import java.io.File
import java.net.URL
import javax.net.ssl.HttpsURLConnection

/** Experimental official CN launcher. The container's target EXE stays the native game. */
internal object OfficialBattleNetLogin {
    private const val PREFS = "wow_official_bnet"
    private const val HELPER = "wow-official-arm64.exe"
    private const val INSTALLER = "Battle.net-Setup-CN.exe"
    private const val SUPPLEMENT = "bundled_components/official-bnet-i386.wcp"
    private const val CN_URL = "https://downloader.battlenet.com.cn/download/getInstallerForGame?os=win&version=LIVE&gameProgram=BATTLENET_APP"
    private const val MAX_INSTALLER = 128L * 1024 * 1024

    fun enabled(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean("enabled", false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
    }

    // Only official-login UI flags; the browser login and game runtime are unchanged.
    private fun uiProfileKey(context: Context): String =
        if (WhpProductSession.available(context)) "whp_ui_profile_v2" else "ui_profile"

    fun uiProfile(context: Context): OfficialBnetUiProfile {
        val whp = WhpProductSession.available(context)
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(uiProfileKey(context), null)
        return OfficialBnetUiProfile.fromId(stored, whp)
    }

    fun setUiProfile(context: Context, profile: OfficialBnetUiProfile) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(uiProfileKey(context), profile.id).apply()
    }

    fun sharedBrowserEngine(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getBoolean("shared_browser_engine", false)

    fun setSharedBrowserEngine(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("shared_browser_engine", enabled).apply()
    }

    fun needsSetup(container: Container): Boolean = !installed(File(container.rootDir, ".wine"))

    fun needsDesktop(container: Container): Boolean = needsSetup(container) || !OfficialWHPIntegration.registered(container)

    private fun installed(prefix: File): Boolean =
        listOf("Program Files (x86)", "Program Files").any {
            File(prefix, "drive_c/$it/Battle.net/Battle.net.exe").isFile
        }

    private fun gameRoot(container: Container): File =
        Container.drivesIterator(container.drives).asSequence()
            .firstOrNull { it[0].equals("G", ignoreCase = true) }?.let { File(it[1]) }
            ?: error("找不到现有游戏 G: 盘")

    internal fun validate(context: Context, root: File) {
        check(GameRegion.current(context, root.path) == GameRegion.CN) { "官方战网仅支持国服 CN" }
        val build = WowClientDownloader.readBuildInfo(File(root, WowClientDownloader.BUILD_INFO))
        check(build != null && build["Product"] == WowClientDownloader.TARGET_PRODUCT &&
                build["Branch"].equals("cn", ignoreCase = true) &&
                File(root, "Data").isDirectory &&
                File(root, "_forever_/Wow-ARM64.exe").isFile) {
            "需要已有的国服 wowf ARM64 游戏目录，不能从战网重新安装游戏"
        }
    }

    /** Restore only files previously removed from this exact Proton build.
     * Only the dedicated official test prefix may reconcile core builtins.
     */
    @Synchronized
    fun prepare(context: Context, container: Container, root: File, proton: File, onStatus: (String) -> Unit) {
        // Diagnostics must exist even if Wine never starts.
        log(context, "prepare begin: official CN mode; runtime=${proton.name}")
        try {
            val officialAuth = container.id == OFFICIAL_CONTAINER_ID
            check(officialAuth || container.id == SHARED_ENGINE_BROWSER_ID) { "Experimental engine requires isolated test prefix" }
            if (officialAuth) validate(context, root)
            val prefix = File(container.rootDir, ".wine")
            val runtime = File(proton, "lib/wine/i386-windows")
            val syswow64 = File(prefix, "drive_c/windows/syswow64")
            val runtimeMarker = File(proton, ".official-bnet-i386-11.0-3-v1")
            val prefixMarker = File(prefix, ".official-bnet-i386-11.0-3-v1")
            fun report(stage: String) {
                log(context, "$stage runtimeFiles=${runtime.listFiles()?.count { it.isFile } ?: 0} " +
                    "prefixFiles=${syswow64.listFiles()?.count { it.isFile } ?: 0} " +
                    OfficialBnetComponents.describe(runtime, syswow64))
            }
            report("before")
            if (!runtimeMarker.isFile || !prefixMarker.isFile ||
                !OfficialBnetComponents.ready(runtime, syswow64)) {
                onStatus("补齐现有 Proton 的官方战网组件…")
                val scratch = File(context.cacheDir, "official-bnet-i386-map")
                check(scratch.isDirectory || scratch.mkdirs()) { "无法创建组件映射目录" }
                var runtimeEntries = 0
                var prefixEntries = 0
                var skipped = 0
                var lastEntry = ""
                val extracted = TarCompressorUtils.extract(
                    TarCompressorUtils.Type.ZSTD, context, SUPPLEMENT, scratch
                ) { file, _ ->
                    val rel = file.relativeTo(scratch).invariantSeparatorsPath
                    lastEntry = rel
                    val base: File
                    val sub: String
                    when {
                        rel.startsWith("runtime/lib/wine/i386-windows/") -> {
                            base = proton
                            sub = rel.removePrefix("runtime/")
                            runtimeEntries++
                        }
                        rel.startsWith("prefix/") -> {
                            base = prefix
                            sub = rel.removePrefix("prefix/").removePrefix("./").removePrefix(".wine/")
                            if (!sub.startsWith("drive_c/")) return@extract null
                            prefixEntries++
                        }
                        else -> return@extract null
                    }
                    val target = File(base, sub)
                    if (target.exists()) { skipped++; return@extract null }
                    check(target.canonicalPath.startsWith(base.canonicalPath + File.separator)) {
                        "Invalid supplement path: $rel"
                    }
                    target.parentFile?.mkdirs()
                    target
                }
                log(context, "extract=$extracted runtimeEntries=$runtimeEntries prefixEntries=$prefixEntries " +
                    "skipped=$skipped lastEntry=$lastEntry")
                report("after archive")
                check(extracted) { "官方战网补充包解压失败：$lastEntry" }
                // The prefix pack contains only a subset of built-in DLLs.
                // Match ContainerManager.extractCommonDlls for existing prefixes.
                val copied = OfficialBnetComponents.populateSyswow64(runtime, syswow64)
                log(context, "syswow64 copied=$copied")
                report("after populate")
                check(OfficialBnetComponents.ready(runtime, syswow64)) {
                    "官方战网 32 位组件准备失败：" + OfficialBnetComponents.describe(runtime, syswow64)
                }
                runtimeMarker.writeText("11.0-3-v1")
                prefixMarker.writeText("11.0-3-v1")
            }
            onStatus("核对独立战网环境的 Wine 核心 DLL…")
            OfficialBnetComponents.reconcileCore(File(proton, "lib/wine"), prefix,
                container.basePrefix.takeIf { it.isNotBlank() }?.let { File(it) }) { log(context, it) }
            log(context, "isolated prefix core hash verification OK; id=" + container.id)
            onStatus("检查现有 FEXCore 2609 WoW64 模块…")
            OfficialBnetFex.ensure(context, container, proton) { log(context, it) }
            if (officialAuth && !installed(prefix)) {
                onStatus("下载官方国服战网安装器…")
                log(context, "installer download begin")
                downloadInstaller(context)
                log(context, "installer download ready")
            }
            log(context, "prepare complete: id=${container.id}; officialAuth=$officialAuth; runtime=${proton.name}; dxwrapper=${container.dxWrapper}")
        } catch (e: Exception) {
            log(context, "prepare FAILED: " + e.javaClass.simpleName + ": " + e.message)
            throw e
        }
    }

    private fun cacheFile(context: Context) = File(context.filesDir, "official-bnet/$INSTALLER")

    private fun isPe(file: File): Boolean = file.isFile && file.length() in 64..MAX_INSTALLER &&
        file.inputStream().use { it.read() == 'M'.code && it.read() == 'Z'.code }

    internal fun downloadInstaller(context: Context): File {
        val destination = cacheFile(context)
        if (isPe(destination)) return destination
        check(destination.parentFile!!.isDirectory || destination.parentFile!!.mkdirs())
        val part = File(destination.parentFile, destination.name + ".part")
        var url = URL(CN_URL)
        try {
            repeat(8) {
                check(url.protocol == "https") { "战网下载拒绝非 HTTPS 重定向" }
                val connection = url.openConnection() as HttpsURLConnection
                try {
                    connection.connectTimeout = 20000
                    connection.readTimeout = 60000
                    connection.instanceFollowRedirects = false
                    val status = connection.responseCode
                    if (status in 300..399) {
                        url = URL(url, connection.getHeaderField("Location") ?: error("下载重定向缺少地址"))
                        return@repeat
                    }
                    check(status == 200) { "国服战网安装器下载失败 HTTP $status" }
                    connection.inputStream.use { input ->
                        part.outputStream().use { output ->
                            val buffer = ByteArray(65536)
                            var total = 0L
                            while (true) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                total += count
                                check(total <= MAX_INSTALLER) { "战网安装器大小异常" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    check(isPe(part)) { "下载的安装器不是 Windows PE 文件" }
                    check(part.renameTo(destination)) { "无法保存战网安装器" }
                    return destination
                } finally { connection.disconnect() }
            }
            error("战网下载重定向次数过多")
        } finally { part.delete() }
    }

    /** Executed after prefix setup. No browser tokens are exchanged with official Battle.net. */
    fun start(context: Context, container: Container): String {
        check(container.id == OFFICIAL_CONTAINER_ID) { "Official login requires isolated test prefix" }
        val root = gameRoot(container)
        validate(context, root)
        BattleNetBrowserLogin.cancel()
        val prefix = File(container.rootDir, ".wine")
        val runtime = File(ImageFs.getSharedProtonDir(context), container.wineVersion.removeSuffix("-1") + "/lib/wine")
        OfficialBnetComponents.verifyCore(runtime, prefix,
            container.basePrefix.takeIf { it.isNotBlank() }?.let { File(it) })
        log(context, "prelaunch core hash verification OK; id=" + container.id)
        val directory = File(prefix, "drive_c/wow-official")
        check(directory.isDirectory || directory.mkdirs())
        context.assets.open(HELPER).use { input ->
            File(directory, HELPER).outputStream().use { input.copyTo(it) }
        }
        val probe = File(directory, "d3d11-probe-x86.exe")
        val marker = File(directory, "gpu-probe")
        if (container.dxWrapper == OfficialGpuEngine.ENTRY) {
            context.assets.open("d3d11-probe-x86.exe").use { input ->
                probe.outputStream().use { input.copyTo(it) }
            }
            marker.writeText("1")
            log(context, "32-bit D3D11 hardware-device probe armed")
        } else marker.delete()
        if (!installed(prefix)) {
            val installer = cacheFile(context)
            check(isPe(installer)) { "国服战网安装器尚未准备" }
            installer.copyTo(File(directory, INSTALLER), overwrite = true)
        }
        val desktop = File(directory, "registration-desktop")
        if (needsDesktop(container)) desktop.writeText("1") else desktop.delete()
        OfficialWHPIntegration.prepare(context, container, directory, !installed(prefix)) { log(context, it) }
        log(context, "start: WHP port; isolated Windows prefix; shared game executable unchanged; setup=" + needsSetup(container))
        return "C:\\wow-official\\$HELPER"
    }

    fun export(context: Context, container: Container) {
        OfficialWHPIntegration.cancel()
        summarizeBattleNetLogs(context, container)
        runCatching {
            val source = File(container.rootDir, ".wine/drive_c/wow-official/official.log")
            if (source.isFile && source.length() <= 1024 * 1024) {
                val target = File(SharedCache.dir(context, "logs"), "official-bnet-helper.log")
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
            }
            val connection = File(gameRoot(container), "_forever_/Logs/Connection.log")
            if (connection.isFile && connection.length() in 1..(10L * 1024 * 1024)) {
                val target = File(SharedCache.dir(context, "logs"), "official-bnet-Connection.log")
                target.parentFile?.mkdirs()
                connection.copyTo(target, overwrite = true)
            }
        }
    }

    // Bounded keyword counts only, never raw log lines, account identifiers or tokens.
    private fun summarizeBattleNetLogs(context: Context, container: Container) {
        runCatching {
            val userDir = File(container.rootDir, ".wine/drive_c/users")
            val roots = userDir.listFiles().orEmpty().filter { it.isDirectory && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .flatMap { user -> listOf(File(user, "AppData/Local/Battle.net"), File(user, "AppData/Roaming/Battle.net")) } +
                listOf(File(container.rootDir, ".wine/drive_c/ProgramData/Battle.net"))
            val files = roots.filter { it.isDirectory }.flatMap { root ->
                root.walkTopDown().maxDepth(4).onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                    .filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) &&
                        it.name.endsWith(".log", true) }.take(100).toList()
            }.sortedByDescending { it.lastModified() }.take(12)
            val keys = listOf("cef", "mojo", "renderer", "gpu process", "timeout", "crash", "exception", "stack overflow",
                "c0000005", "c00000fd", "80000003", "c000001d", "c0000409", "c0000135", "c000007b",
                "STATUS_INVALID_PARAMETER", "renderer process", "render process", "network service",
                "libcef.dll", "failed to launch", "exited", "javascript", "v8")
            val counts = IntArray(keys.size)
            for (file in files) {
                val tail = java.io.RandomAccessFile(file, "r").use { input ->
                    val n = minOf(input.length(), 131072L).toInt()
                    input.seek(input.length() - n)
                    ByteArray(n).also { input.readFully(it) }.toString(Charsets.UTF_8)
                }
                keys.forEachIndexed { i, key -> counts[i] += Regex(Regex.escape(key), RegexOption.IGNORE_CASE).findAll(tail).count() }
            }
            log(context, "Battle.net log tail summary files=" + files.size + " " + keys.mapIndexed { i, key -> "$key=" + counts[i] }.joinToString(" "))
        }.onFailure { log(context, "Battle.net log tail summary unavailable") }
    }

    private fun log(context: Context, message: String) {
        runCatching {
            val file = File(SharedCache.dir(context, "logs"), "official-bnet.log")
            file.parentFile?.mkdirs()
            file.appendText(message + "\n")
        }
    }
}
