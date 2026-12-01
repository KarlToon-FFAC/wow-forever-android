package app.gamenative.ui.screen.wow

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.gamenative.utils.LsfgVkManager
import com.winlator.container.Container
import com.winlator.renderer.lsfg.LosslessScaling
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Replace a working import only after the native loader accepts all required shader resources. */
internal fun installLsfgDll(input: InputStream, target: File, validate: (File, File) -> Boolean) {
    val directory = requireNotNull(target.parentFile)
    Files.createDirectories(directory.toPath())
    val staged = File.createTempFile("import-", ".dll", directory)
    try {
        staged.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                require(total <= 256L * 1024 * 1024) { "所选文件超过 256 MB，请选择 Lossless.dll。" }
                output.write(buffer, 0, n)
            }
        }
        val probe = File.createTempFile("verify-", ".lsfgcache", directory)
        try {
            require(validate(staged, probe)) { "这个文件未包含当前 LSFG 支持的着色器。请从 Steam 安装目录选择 Lossless.dll。" }
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            probe.delete()
        }
    } finally {
        staged.delete()
    }
}

internal object WowFrameGeneration {
    private fun prefs(context: Context) = context.getSharedPreferences("wow_lsfg", Context.MODE_PRIVATE)
    fun dll(context: Context) = File(context.noBackupFilesDir, "lsfg/Lossless.dll")
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
    fun enable(context: Context, value: Boolean) { prefs(context).edit().putBoolean("enabled", value).apply() }

    fun prepare(context: Context, container: Container) {
        LsfgVkManager.resetNativeSession()
        val source = dll(context)
        val armed = source.isFile && enabled(context)
        container.putExtra(LsfgVkManager.EXTRA_ARMED, armed.toString())
        if (!armed) return
        val dest = LsfgVkManager.dllFile(container).toPath()
        Files.createDirectories(dest.parent!!)
        if (!Files.exists(dest) || !Files.isSameFile(dest, source.toPath())) {
            // Both paths are app-private. The source is atomically replaced on reimport.
            val staged = dest.resolveSibling("Lossless.dll.installing")
            Files.deleteIfExists(staged)
            try {
                try {
                    Files.createLink(staged, source.toPath())
                } catch (_: IOException) {
                    Files.copy(source.toPath(), staged)
                }
                Files.move(staged, dest, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(staged)
            }
        }
        if (LsfgVkManager.isNativeBackend(container)) {
            checkNotNull(LsfgVkManager.prepareNativeCache(context, container)) {
                "当前驱动无法准备插帧着色器。可在启动页关闭 LSFG 后继续游戏。"
            }
        }
    }
}

@Composable
internal fun WowFrameGenerationDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imported by remember { mutableStateOf(WowFrameGeneration.dll(context).isFile) }
    var enabled by remember { mutableStateOf(WowFrameGeneration.enabled(context)) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            message = "正在校验着色器…"
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取所选文件")
                        stream.use { installLsfgDll(it, WowFrameGeneration.dll(context), LosslessScaling::verifyImport) }
                    }
                    imported = true
                    enabled = true
                    WowFrameGeneration.enable(context, true)
                    message = "导入成功。进游戏后可在快捷菜单的 LSFG-VK 中调整帧倍率。"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    message = e.localizedMessage ?: "无法导入所选文件，请重试。"
                } finally {
                    busy = false
                }
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("LSFG 插帧") },
        text = {
            Column {
                Text("在电脑的 Steam 库中右键 Lossless Scaling → 管理 → 浏览本地文件，将 Lossless.dll 复制到手机后在这里选择它。")
                if (imported) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("允许游戏使用 LSFG", Modifier.weight(1f))
                        Switch(checked = enabled, enabled = !busy, onCheckedChange = {
                            enabled = it
                            WowFrameGeneration.enable(context, it)
                        })
                    }
                    Text("首次导入默认 2×。可在游戏内切换为关闭。")
                }
                message?.let { Text(it, Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = { TextButton(enabled = !busy, onClick = { picker.launch(arrayOf("*/*")) }) {
            Text(if (imported) "替换文件" else "选择 Lossless.dll")
        } },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("完成") } },
    )
}
