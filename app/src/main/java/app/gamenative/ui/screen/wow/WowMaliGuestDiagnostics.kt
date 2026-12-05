package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.core.TarCompressorUtils
import com.winlator.xenvironment.ImageFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** Exclusive side-by-side test APK. No game directory or account is used. */
internal object WowMaliGuestDiagnostics {
    private const val ASSETS = "mali_guest"
    private const val WRAPPER = "wrapper.tzst"
    private const val PIN = "1a546621cf285b50a6de47aeb0ada4a298d41ac24fc5ca2cdc46673859056d37"
    private const val EXE = "WFP-D3D11-Smoke-arm64.exe"
    private const val PROTON = "proton-11.0-90624-arm64ec-1"
    private const val LEGACY_DXVK = "2.4.1-wow-aarch64-test-1"

    fun isDiagnosticApk(context: Context) = WowSystemGuestEnvironment.isDiagnosticPackage(context.packageName)
    fun isMaleoonApk(context: Context) = context.packageName == WowSystemGuestEnvironment.MALEOON_PACKAGE
    fun expectedFamily(context: Context) = if (isMaleoonApk(context)) GpuFamily.MALEOON else GpuFamily.MALI
    private fun profile(context: Context) = if (isMaleoonApk(context)) "maleoon" else "mali"
    private fun root(context: Context) = File(context.filesDir, "mali_guest")
    private fun manifest(context: Context): JSONObject {
        check(isDiagnosticApk(context)) { "仅独立 GPU 测试 APK 可安装候选驱动" }
        return JSONObject(context.assets.open("$ASSETS/manifest.json").bufferedReader().use { it.readText() }).also {
            check(it.getInt("schema") == 2 && it.getString("wrapper_archive") == PIN &&
                it.getString("profile") == profile(context)) { "候选组件清单不匹配" }
        }
    }
    private fun assetSha(context: Context, name: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        context.assets.open("$ASSETS/$name").use { input ->
            val buf = ByteArray(65536)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    private fun copyVerified(context: Context, name: String, expected: String, target: File) {
        check(assetSha(context, name) == expected) { "组件 SHA256 不匹配: $name" }
        val tmp = File(target.parentFile, target.name + ".part")
        try {
            context.assets.open("$ASSETS/$name").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            check(WowSystemGuestEnvironment.matchesSha256(tmp, expected)) { "组件写入校验失败: $name" }
            check(tmp.renameTo(target)) { "组件安装失败: $name" }
        } finally { tmp.delete() }
    }

    fun report(context: Context): String {
        val folder = root(context)
        return runCatching {
            val runId = File(folder, "run-id.txt").takeIf { it.isFile && it.length() <= 128 }?.readText()?.trim()
            if (runId == null) return "尚未执行 Guest 测试"
            check(WowSystemGuestEnvironment.validRunId(runId)) { "无效运行标识" }
            val raw = File(folder, "report-$runId.txt").takeIf { it.isFile }?.let {
                check(it.length() <= 65536) { "Guest 报告超过上限" }
                it.readText()
            }.orEmpty()
            val exit = File(folder, "exit-$runId.txt").takeIf { it.isFile }?.let {
                check(it.length() <= 256)
                it.readText().trim()
            }
            val preflight = File(folder, "preflight.txt").takeIf { it.isFile && it.length() <= 131072 }?.readText().orEmpty()
            GuestSmokeResult.classify(raw, runId, exit) + "\n" +
                GuestSmokeResult.presentSummary(raw, runId, exit) + "\nrun_id=$runId\nexit=$exit\n" + raw +
                "\n\n=== 原生预检与组件指纹 ===\n" + preflight
        }.getOrElse { "无法读取诊断报告: " + it.message }
    }

    fun prepare(context: Context, identity: GpuIdentity, raw: RawVulkanReport, installBase: () -> Unit): String {
        check(isDiagnosticApk(context)) { "非诊断 APK" }
        val maleoon = isMaleoonApk(context)
        check(WowGraphicsBackends.classify(identity) == expectedFamily(context) &&
            raw.scope == "android-system" && raw.status == ProbeResult.PASS &&
            raw.fields["vendor_id"] == (if (maleoon) "6629" else "5045") &&
            raw.sampleStatus("rgba8") == "PASS") { "需要匹配本 APK 的真实 GPU vendor / Vulkan / RGBA8 PASS" }
        val api = checkNotNull(raw.physicalApi)
        WowSystemGuestEnvironment.safeVersionForProfile(api, maleoon)
        val m = manifest(context)
        val folder = root(context)
        check(folder.isDirectory || folder.mkdirs())
        for (name in listOf(EXE, "d3d11.dll", "dxgi.dll"))
            copyVerified(context, name, m.getString(name), File(folder, name))
        val runId = UUID.randomUUID().toString()
        for (name in listOf("report.txt", "exit.txt", "run-id.txt", "preflight.txt")) {
            val old = File(folder, name)
            check(!old.exists() || old.delete()) { "无法清除上次报告: $name" }
        }
        folder.listFiles()?.filter {
            (it.name.startsWith("exit-") || it.name.startsWith("report-")) &&
                (it.name.endsWith(".txt") || it.name.endsWith(".tmp"))
        }?.forEach { it.delete() }
        File(folder, "run-id.txt").writeText(runId)
        File(folder, "preflight.txt").writeText(raw.display() + "\n\n组件清单:\n" + m.toString(2))
        installBase()
        val id = if (maleoon) WowSystemGuestEnvironment.MALEOON_ID else WowSystemGuestEnvironment.DIAGNOSTIC_ID
        val config = JSONObject().apply {
            put("id", id)
            put("name", if (maleoon) "Maleoon D3D11 Diagnostic" else "Mali D3D11 Diagnostic")
            put("screenSize", "1280x720")
            put("graphicsDriver", "Wrapper-gamenative")
            put("graphicsDriverVersion", "System")
            put("graphicsDriverConfig", "version=System,adrenotoolsTurnip=0,gpuName=Device,resourceType=buffer,bcnEmulation=auto,quality=high")
            put("displayRenderer", "vulkan")
            // Install known base prefix. Candidate DLLs are loaded from G: (verified inside Guest).
            put("dxwrapper", "dxvk-$LEGACY_DXVK")
            put("dxwrapperConfig", "version=$LEGACY_DXVK")
            put("wineVersion", PROTON)
            put("containerVariant", "bionic")
            put("fexcoreVersion", "2609-0")
            put("drives", "G:${folder.absolutePath}")
            put("executablePath", "G:\\$EXE")
            put("execArgs", "")
            put("envVars", "PROTON_NO_NTSYNC=1 WINEESYNC=0 PULSE_LATENCY_MSEC=144")
            put("wow64Mode", true)
            put("useDRI3", true)
            put("portraitMode", false)
            put("startupSelection", Container.STARTUP_SELECTION_AGGRESSIVE.toInt())
            put("wincomponents", "direct3d=0,directsound=0,directinput8=0,directinput=0,directmusic=0,directshow=0,directplay=0,vcrun2010=0,wmdecoder=0,opengl=0")
        }
        val manager = ContainerManager(context)
        val container = manager.getContainerById(id)?.apply { loadData(config) }
            ?: checkNotNull(manager.createContainer(id, config)) { "诊断容器创建失败" }
        container.putExtra(WowSystemGuestEnvironment.RUN_ID, runId)
        container.putExtra(WowSystemGuestEnvironment.RAW_API, api.toString())
        container.putExtra(WowSystemGuestEnvironment.WRAPPER_SHA, m.getString("wrapper_lib"))
        container.putExtra(WowSystemGuestEnvironment.ICD_SHA, m.getString("wrapper_icd"))
        container.saveData()
        return id
    }

    /** Invoked after ImageFS and Wine prefix setup, not before it. */
    fun installWrapper(context: Context, container: Container) {
        check(WowSystemGuestEnvironment.matchesDiagnosticPackage(container, context.packageName))
        val m = manifest(context)
        val fs = ImageFs.find(context)
        check(fs.rootDir.canonicalPath.startsWith(context.filesDir.canonicalPath + "/"))
        check(assetSha(context, WRAPPER) == PIN) { "Wrapper archive SHA256 不匹配" }
        val folder = root(context)
        for (name in listOf(EXE, "d3d11.dll", "dxgi.dll"))
            check(WowSystemGuestEnvironment.matchesSha256(File(folder, name), m.getString(name))) { "候选文件已变化: $name" }
        check(TarCompressorUtils.extract(TarCompressorUtils.Type.ZSTD, context, "$ASSETS/$WRAPPER", fs.rootDir)) {
            "固定 Wrapper 解包失败"
        }
        check(WowSystemGuestEnvironment.matchesSha256(File(fs.libDir, "libvulkan_wrapper.so"), m.getString("wrapper_lib")))
        check(WowSystemGuestEnvironment.matchesSha256(File(fs.shareDir, "vulkan/icd.d/wrapper_icd.aarch64.json"), m.getString("wrapper_icd")))
    }
}

internal object GuestSmokeResult {
    fun presentSummary(raw: String, runId: String, exit: String?): String {
        if (!classify(raw, runId, exit).startsWith("Guest D3D11")) return "DXGI Present：未取得完整通过证据"
        val fields = raw.lineSequence().filter { it.contains('=') }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        if (fields.keys.none { it.startsWith("present_") }) return "DXGI Present：旧版报告未测试"
        val complete = fields["offscreen_sequence"] == "COMPLETE" &&
            fields["present_swapchain"] == "PASS" && fields["present_backbuffer"] == "PASS" &&
            fields["present_frames"] == "3" && fields["present_calls"] == "PASS" &&
            (1..3).all { fields["present_frame_${it}_hresult"] == "0x00000000" }
        return if (complete) "DXGI Present：3/3 调用和回读通过；仍需人工确认 Android 屏幕红绿蓝"
            else "DXGI Present：未取得完整通过证据"
    }

    fun classify(raw: String, runId: String, exit: String?): String {
        if (!Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(runId)) return "INVALID"
        if (exit == null) return "未完成：尚无本次 Wine 退出证据"
        val exitFields = exit.split(':')
        if (exitFields.size != 2 || exitFields[0] != runId) return "INVALID：退出记录不属于本次测试"
        val code = exitFields[1].toIntOrNull() ?: return "INVALID"
        if (code != 0) return "FAIL：Wine 退出码 $code"
        if (raw.isBlank()) return "FAIL：进程退出但没有 Guest 报告"
        val fields = linkedMapOf<String, String>()
        if (raw.length > 65536) return "INVALID"
        for (line in raw.lineSequence().filter { it.isNotBlank() }) {
            val i = line.indexOf('=')
            if (i <= 0 || fields.put(line.substring(0,i), line.substring(i+1)) != null) return "INVALID"
        }
        if (fields["schema"] != "1" || fields["scope"] != "guest-d3d11" || fields["run_id"] != runId) return "INVALID"
        if (fields["status"] != "PASS") return "FAIL / PARTIAL / 未结束"
        if (fields["adapter_hardware"] == "FAIL") return "FAIL：DXGI 软件适配器"
        val flags = fields["adapter_flags"]?.toLongOrNull()
        if (flags != null && flags and 2L != 0L) return "FAIL：DXGI 软件适配器标记"
        val required = listOf("candidate_d3d11", "candidate_dxgi", "adapter_hardware", "clear_readback", "shader_compile",
            "sample_rgba8", "sample_bc1", "sample_bc2", "sample_bc3")
        return if (fields["feature_level"] == "0xb000" && flags != null && flags >= 0 &&
            !fields["adapter_name"].isNullOrBlank() && fields["adapter_vendor_id"]?.toLongOrNull() != null &&
            fields["adapter_device_id"]?.toLongOrNull() != null && required.all { fields[it] == "PASS" })
            "Guest D3D11 样本通过（非游戏/呈现 PASS）" else "PARTIAL：缺少完整候选 DLL、FL11_0 或采样证据"
    }
}

@Composable
internal fun MaliGuestScreen(identity: GpuIdentity, onLaunch: (String) -> Unit, installBase: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(WowMaliGuestDiagnostics.report(context)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val label = if (WowMaliGuestDiagnostics.isMaleoonApk(context)) "麒麟 Maleoon" else "天玑 Mali"
        Text("WoW Forever · $label 独立诊断", style = MaterialTheme.typography.headlineSmall)
        Text("仅执行 D3D11 测试，不启动魔兽、不读取账号。GPU: ${identity.renderer}")
        Text("离屏采样通过后将依次显示红、绿、蓝窗口（每色约1.5秒）。请观察是否黑屏、花屏、颜色错误或闪退；DXGI Present 成功不代表屏幕实际呈现。")
        Button(enabled = !busy, onClick = { diagnostics = true }) { Text("原生 Vulkan / AHB 诊断") }
        Button(enabled = !busy && WowGraphicsBackends.classify(identity) == WowMaliGuestDiagnostics.expectedFamily(context), onClick = {
            busy = true
            scope.launch {
                try {
                    message = "正在检查原生 Vulkan…"
                    val raw = WowRawVulkanProbe.run(context.applicationContext)
                    val id = withContext(Dispatchers.IO) {
                        WowMaliGuestDiagnostics.prepare(context.applicationContext, identity, raw, installBase)
                    }
                    message = "正在进入独立 Wine 测试容器；返回后刷新报告"
                    onLaunch(id)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    message = e.message ?: "诊断启动失败"
                } finally { busy = false }
            }
        }) { Text("运行 $label D3D11 测试") }
        Button(enabled = !busy, onClick = { message = WowMaliGuestDiagnostics.report(context) }) { Text("刷新 Guest 报告") }
        Button(enabled = !busy, onClick = {
            context.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(
                android.content.ClipData.newPlainText("$label D3D11 diagnostics",message))
        }) { Text("复制报告") }
        Text(message)
    }
    if (diagnostics) RawGpuDiagnosticsDialog(identity) { diagnostics=false }
}
