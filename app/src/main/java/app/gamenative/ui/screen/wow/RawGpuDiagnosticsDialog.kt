package app.gamenative.ui.screen.wow

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
internal fun RawGpuDiagnosticsDialog(identity: GpuIdentity, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<RawVulkanReport?>(null) }
    var ahbReport by remember { mutableStateOf<RawVulkanReport?>(null) }
    var running by remember { mutableStateOf(false) }
    val decision = WowGraphicsBackends.resolve(identity, report?.evidence() ?: CapabilityEvidence())
    val summary = WowGraphicsBackends.describe(identity,decision) +
        (report?.let { "\n\n"+it.display() } ?: "\n\n真实 Vulkan 未测试") +
        (ahbReport?.let { "\n\n"+it.display() } ?: "\n\nAHB 未测试")
    AlertDialog(
        onDismissRequest = { if(!running) onDismiss() },
        title = { Text("GPU 后端诊断") },
        text = {
            Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())) {
                Text(summary)
                Spacer(Modifier.height(8.dp))
                Button(enabled = !running, onClick = {
                    running=true
                    scope.launch {
                        try { report=WowRawVulkanProbe.run(context.applicationContext) }
                        finally { running=false }
                    }
                }) { Text(if(running) "探测中…" else "测试真实系统 Vulkan") }
                Button(enabled = !running, onClick = {
                    running=true
                    scope.launch {
                        try { ahbReport=WowRawVulkanProbe.run(context.applicationContext, ahb=true) }
                        finally { running=false }
                    }
                }) { Text(if(running) "探测中…" else "测试 AHardwareBuffer 图像导入") }
                Text("AHB 仅验证同一 Vulkan 设备导入及回读，不代表跨进程呈现。")
            }
        },
        confirmButton = { TextButton(enabled = !running, onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            TextButton(enabled = !running,onClick = {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("WFP GPU diagnostics",summary))
            }) { Text("复制报告") }
        },
    )
}
