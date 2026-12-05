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

    suspend fun run(context: Context, ahb: Boolean = false): RawVulkanReport = withContext(Dispatchers.IO) {
        val reportScope = if (ahb) "android-ahb" else "android-system"
        fun failure(reason: String) = RawVulkanProtocol.failure(reason, reportScope)
        val binary = File(context.applicationInfo.nativeLibraryDir, EXECUTABLE)
        if (!binary.isFile || !binary.canExecute())
            return@withContext failure("未打包 Vulkan 探针，请使用多 GPU 验证 APK")
        var output: File? = null
        var child: Process? = null
        try {
            val reportFile = File.createTempFile("wfp-vulkan-", ".txt", context.cacheDir)
            output = reportFile
            val builder = ProcessBuilder(if (ahb) listOf(binary.absolutePath, "--ahb") else listOf(binary.absolutePath))
                .redirectOutput(reportFile)
                .redirectError(File("/dev/null"))
            // The Android system loader must not inherit a custom desktop ICD or Turnip selection.
            builder.environment().keys.toList().filter {
                it.startsWith("ADRENOTOOLS_") || it.startsWith("VK_") ||
                    it.startsWith("TU_") || it.startsWith("WRAPPER_") ||
                    it == "LD_PRELOAD" || it == "LD_LIBRARY_PATH"
            }.forEach { builder.environment().remove(it) }
            val process = builder.start()
            child = process
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS)
            while (true) {
                if (reportFile.length() > RawVulkanProtocol.MAX_BYTES) {
                    return@withContext failure("系统 Vulkan 探针报告超过上限")
                }
                if (process.waitFor(100, TimeUnit.MILLISECONDS)) break
                if (System.nanoTime() >= deadline) {
                    return@withContext failure("系统 Vulkan 探针超时（15秒），已请求终止独立子进程")
                }
            }
            if (reportFile.length() > RawVulkanProtocol.MAX_BYTES) {
                failure("系统 Vulkan 探针报告超过上限")
            } else {
                RawVulkanProtocol.parse(reportFile.readText(Charsets.UTF_8), process.exitValue(), reportScope)
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            failure("探针被中断")
        } catch (e: Exception) {
            failure("探针启动/读取失败: ${e.javaClass.simpleName}")
        } finally {
            child?.let { if (it.isAlive) it.destroyForcibly() }
            output?.delete()
        }
    }
}
