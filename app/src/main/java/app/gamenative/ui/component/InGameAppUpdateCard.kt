package app.gamenative.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.gamenative.utils.AppUpdater
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.File

/**
 * Compact in-game app update bar and modal installer inside QuickMenu.
 * Supports downloading and patching WFDP incremental packages directly during gameplay
 * with transparent fallback to the full APK and resume-after-permission-grant handling.
 */
@Composable
internal fun InGameAppUpdateBar(
    updates: AppUpdater.RepositoryUpdates,
    onUpdatesRefreshed: (AppUpdater.RepositoryUpdates) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var checking by remember { mutableStateOf(false) }
    var showDialog by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var downloadedApk by remember { mutableStateOf<File?>(null) }
    var needsInstallPermission by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var statusTip by remember { mutableStateOf<String?>(null) }

    val release = updates.release

    fun readyApk(): File? = release?.let { target ->
        downloadedApk?.takeIf { it.exists() && (target.sizeBytes <= 0L || it.length() == target.sizeBytes) }
    }

    fun tryInstall(apk: File) {
        if (AppUpdater.canInstall(context)) {
            needsInstallPermission = false
            AppUpdater.install(context, apk)
        } else {
            needsInstallPermission = true
        }
    }

    fun startUpdate() {
        val target = release ?: return
        if (downloading) return
        readyApk()?.let { apk ->
            showDialog = true
            tryInstall(apk)
            return
        }
        showDialog = true
        downloading = true
        progress = 0f
        errorText = null
        needsInstallPermission = false
        scope.launch {
            try {
                val apk = AppUpdater.download(context, target) { p -> progress = p }
                downloadedApk = apk
                downloading = false
                tryInstall(apk)
            } catch (e: Exception) {
                Timber.e(e, "In-game incremental app update failed")
                errorText = e.message ?: "下载失败"
                downloading = false
            }
        }
    }

    DisposableEffect(lifecycleOwner, needsInstallPermission, downloadedApk) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && needsInstallPermission && AppUpdater.canInstall(context)) {
                needsInstallPermission = false
                downloadedApk?.takeIf { it.exists() }?.let { AppUpdater.install(context, it) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        updates.upstream?.notice?.let { notice ->
            Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (release != null) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "发现新版本 ${release.version}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val sizeSummary = when {
                            downloading && release.hasDelta && progress >= 0.85f -> "合成安装包 ${(progress * 100).toInt()}%"
                            downloading -> "下载中 ${(progress * 100).toInt()}%"
                            release.hasDelta -> "增量包 ${AppUpdater.formatBytes(release.deltaSizeBytes)}（原 ${AppUpdater.formatBytes(release.sizeBytes)}）"
                            release.sizeBytes > 0L -> "全量包 ${AppUpdater.formatBytes(release.sizeBytes)}"
                            else -> "点击查看更新说明"
                        }
                        Text(sizeSummary, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    OutlinedButton(
                        onClick = { showDialog = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("详情", style = MaterialTheme.typography.labelSmall) }
                    Button(
                        onClick = ::startUpdate,
                        enabled = !downloading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = when {
                                downloading -> "${(progress * 100).toInt()}%"
                                readyApk() != null -> "立即安装"
                                release.hasDelta -> "增量更新"
                                else -> "立即更新"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    enabled = !checking,
                    onClick = {
                        checking = true
                        statusTip = null
                        scope.launch {
                            val fresh = AppUpdater.repositoryUpdates(refresh = true)
                            onUpdatesRefreshed(fresh)
                            checking = false
                            if (fresh.release == null) statusTip = "当前已是最新版本"
                        }
                    },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                ) {
                    Text(if (checking) "正在检查版本更新…" else "检查版本更新（支持增量升级）", style = MaterialTheme.typography.bodySmall)
                }
                statusTip?.let { tip ->
                    Text(tip, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showDialog && release != null) {
        AlertDialog(
            onDismissRequest = { if (!downloading) showDialog = false },
            title = {
                Text(
                    text = "应用内更新（${release.version}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (release.hasDelta || release.sizeBytes > 0L) {
                        Text(
                            text = if (release.hasDelta) {
                                "增量升级包：${AppUpdater.formatBytes(release.deltaSizeBytes)}（原全量 ${AppUpdater.formatBytes(release.sizeBytes)}）"
                            } else {
                                "全量安装包：${AppUpdater.formatBytes(release.sizeBytes)}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    if (release.notes.isNotBlank()) {
                        Text(
                            text = release.notes,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                    if (downloading) {
                        val stage = when {
                            release.hasDelta && progress >= 0.85f -> "正在本地校验并合成签名安装包"
                            release.hasDelta -> "正在下载增量补丁"
                            else -> "正在下载全量安装包"
                        }
                        Text("$stage：${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                    if (needsInstallPermission) {
                        Text(
                            text = "安装包已合成完毕。请授予“安装未知应用”权限，授权后返回游戏将自动调起安装。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary,
                        )
                    }
                    errorText?.let { err ->
                        Text("更新出错：$err", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                when {
                    needsInstallPermission -> Button(onClick = { AppUpdater.openInstallPermissionSettings(context) }) {
                        Text("去开启安装权限")
                    }
                    readyApk() != null -> Button(onClick = { readyApk()?.let(::tryInstall) }) {
                        Text("立即安装")
                    }
                    else -> Button(onClick = ::startUpdate, enabled = !downloading) {
                        Text(
                            when {
                                downloading -> "处理中…"
                                release.hasDelta -> "下载增量包并安装"
                                else -> "下载并安装"
                            },
                        )
                    }
                }
            },
            dismissButton = {
                if (!downloading) {
                    TextButton(onClick = { showDialog = false }) { Text("稍后") }
                }
            },
        )
    }
}
