package app.gamenative.ui.screen.wow

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Process-level isolation: the native probe does not instantiate PluviaApp or load Wine.
 * No user-supplied executable or arguments. A bounded watchdog kills the child on timeout.
 */
internal object WowRawVulkanProbe {
    private const val EXECUTABLE = "libwfp_vulkan_probe.so"
    private const val TIMEOUT_SECONDS = 15L

    suspend fun run(context: Context): RawVulkanReport = withContext(Dispatchers.IO) {
        val binary = File(context.applicationInfo.nativeLibraryDir, EXECUTABLE)
        if (!binary.isFile || !binary.canExecute())
            return@withContext RawVulkanProtocol.failure("未打包 Vulkan 探针，请使用多 GPU 验证 APK")
        val output = File.createTempFile("wfp-vulkan-", ".txt", context.cacheDir)
        var child: Process? = null
        try {
            val builder = ProcessBuilder(binary.absolutePath)
                .redirectOutput(output)
                .redirectError(File("/dev/null"))
            // The Android system loader must not inherit a custom desktop ICD or Turnip selection.
            builder.environment().keys.toList().filter {
                it.startsWith("ADRENOTOOLS_") || it.startsWith("VK_") ||
                    it.startsWith("TU_") || it.startsWith("WRAPPER_") ||
                    it == "LD_PRELOAD" || it == "LD_LIBRARY_PATH"
            }.forEach { builder.environment().remove(it) }
            val process = builder.start()
            child = process
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                RawVulkanProtocol.failure("系统 Vulkan 探针超时（15秒），已终止独立子进程")
            } else if (output.length() > RawVulkanProtocol.MAX_BYTES) {
                RawVulkanProtocol.failure("系统 Vulkan 探针报告超过上限")
            } else {
                RawVulkanProtocol.parse(output.readText(Charsets.UTF_8), process.exitValue())
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            RawVulkanProtocol.failure("探针被中断")
        } catch (e: Exception) {
            RawVulkanProtocol.failure("探针启动/读取失败: ${e.javaClass.simpleName}")
        } finally {
            child?.let { if (it.isAlive) it.destroyForcibly() }
            output.delete()
        }
    }
}
