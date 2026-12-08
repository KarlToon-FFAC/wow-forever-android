package app.gamenative.ui.screen.wow.auth

import android.content.Context
import app.gamenative.utils.SharedCache
import java.io.File
import java.io.InputStream
import kotlin.concurrent.thread

/** Persistent stage markers and bounded, allowlisted native diagnostic output. */
internal class WhpSessionLog private constructor(private val privateDir: File, private val publicDir: File) {
    private val start = System.nanoTime()
    private val events = File(privateDir, "whp-startup.log")
    private val publicEvents = File(publicDir, "whp-startup.log")
    private val native = File(privateDir, "whp-native-private.log")
    private val publicNative = File(publicDir, "whp-native-summary.log")
    private var count = 0
    private var nativeBytes = 0L
    private var summaryLines = 0

    init {
        for (file in listOf(events, publicEvents, native, publicNative).distinct()) {
            runCatching { file.parentFile?.mkdirs(); file.writeText("") }
        }
        event("begin diagnostic-v2")
    }

    @Synchronized
    fun event(message: String) {
        if (++count > 1000) return
        val line = "+%dms %s\n".format((System.nanoTime() - start) / 1_000_000, message.take(500))
        for (file in listOf(events, publicEvents).distinct()) runCatching { file.appendText(line) }
        android.util.Log.i("WHP", message.take(500))
    }

    fun failure(stage: String, t: Throwable) {
        event("$stage failed type=${t.javaClass.simpleName}")
        // Details remain private; never export raw exception paths or credentials.
        synchronized(this) {
            runCatching { if (native.length() < MAX_BYTES) native.appendText(t.stackTraceToString().take(8192) + "\n") }
        }
    }

    @Synchronized
    fun output(label: String, line: String) {
        if (nativeBytes < MAX_BYTES) {
            val text = "$label: ${line.take(2048)}\n"
            runCatching { native.appendText(text); nativeBytes += text.toByteArray().size }
        }
        val safe = summarize(line) ?: return
        if (summaryLines++ < 500) runCatching { publicNative.appendText("$label: $safe\n") }
    }

    fun drain(label: String, input: InputStream) = thread(name = "WHP-output-$label", isDaemon = true) {
        try {
            input.bufferedReader().useLines { lines -> lines.forEach { output(label, it) } }
        } catch (e: Exception) { failure("output-$label", e) }
        finally { event("output-$label closed") }
    }

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        @Volatile private var active: WhpSessionLog? = null
        fun begin(context: Context): WhpSessionLog {
            val privateDir = File(context.filesDir, "whp-logs")
            val publicDir = SharedCache.dir(context, "logs/whp")
            return WhpSessionLog(privateDir, publicDir).also {
                active = it
                it.event("shared-log=${publicDir.absolutePath.startsWith("/storage/")}")
            }
        }
        fun current(): WhpSessionLog? = active

        internal fun summarize(line: String): String? {
            val lower = line.lowercase()
            val kinds = listOf(
                "cannot link executable", "cannot locate symbol", "library not found",
                "permission denied", "no such file or directory", "address already in use",
                "file name too long", "connection refused", "could not connect", "cannot open display",
                "nodrv_createwindow", "failed to load", "failed to initialize", "unhandled exception",
                "wineserver", "fdsan", "vulkan", "dxvk", "fex", "segmentation fault"
            ).filter { lower.contains(it) }
            val channel = Regex("""\b(?:err|warn):[a-zA-Z0-9_]+:[a-zA-Z0-9_]+""").find(line)?.value
            if (kinds.isEmpty() && channel == null) return null
            val modules = Regex("""\b[A-Za-z0-9_+.-]{1,80}\.(?:dll|so)(?:\.[0-9]+)*\b""", RegexOption.IGNORE_CASE)
                .findAll(line).take(4).map { it.value }.joinToString(",")
            val status = Regex("""\b(?:0x)?[cC]000[0-9a-fA-F]{4}\b""").find(line)?.value
            return listOfNotNull(channel, kinds.takeIf { it.isNotEmpty() }?.joinToString(","),
                modules.takeIf { it.isNotBlank() }?.let { "modules=$it" }, status?.let { "status=$it" }).joinToString(" ")
        }
    }
}
