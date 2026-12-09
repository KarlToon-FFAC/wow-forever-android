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
    private val summaryCounts = mutableMapOf<String, Int>()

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
        // Expose code location only, not exception messages, paths, or credentials.
        val frame = t.stackTrace.firstOrNull { it.className.startsWith("app.gamenative.ui.screen.wow.auth.Whp") }
        if (frame != null) event("failure site=" + frame.className.substringAfterLast('.') + "." +
            frame.methodName + ":" + frame.lineNumber)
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
        val key = "$label: $safe"
        val repeats = summaryCounts.getOrDefault(key, 0) + 1
        summaryCounts[key] = repeats
        // Preserve first occurrences and exponential repeat markers rather than fill the
        // public report with repeated EGL symbol warnings before later errors arrive.
        if ((repeats == 1 || repeats and (repeats - 1) == 0) && summaryLines++ < 500) {
            runCatching { publicNative.appendText(key + (if (repeats == 1) "" else " repeats=$repeats") + "\n") }
        }
    }

    /** Version-only probe has no login arguments; report only classified loader errors. */
    fun versionProbe(label: String, output: String) {
        val lines = output.lineSequence().mapNotNull { versionDiagnostic(it) }.take(8).toList()
        event("loader diagnostic " + label + " lines=" + lines.size + " outputBytes=" + output.toByteArray().size)
        lines.forEach { event("loader " + label + ": " + it) }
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

        internal fun versionDiagnostic(line: String): String? {
            val lower = line.lowercase()
            val patterns = listOf("cannot link executable", "cannot locate symbol", "cannot load", "could not load",
                "failed to load", "failed to initialize", "not found", "no such file", "permission denied",
                "exec format error", "error=13", "error=2", "error=8", "cannot execute", "bad elf",
                "not accessible", "dlopen failed", "invalid elf", "wrong elf", "unsupported", "not executable",
                "segmentation fault", "not permitted", "operation not permitted", "linker", "ntdll", "wine-10.")
            val matched = patterns.filter { lower.contains(it) }
            if (matched.isEmpty()) return null
            // Export error categories and ELF/module/symbol identifiers only, not raw lines or paths.
            val modules = Regex("""\b[A-Za-z0-9_+.-]{1,80}\.(?:dll|so)(?:\.[0-9]+)*\b""", RegexOption.IGNORE_CASE)
                .findAll(line).take(8).map { it.value }.distinct().joinToString(",")
            val symbol = Regex("""cannot locate symbol\s+"([A-Za-z0-9_.$@-]{1,100})"""", RegexOption.IGNORE_CASE)
                .find(line)?.groupValues?.get(1)
            return matched.joinToString(",") + (if (modules.isBlank()) "" else " modules=" + modules) +
                (if (symbol == null) "" else " symbol=" + symbol)
        }

        internal fun summarize(line: String): String? {
            val lower = line.lowercase()
            val kinds = listOf(
                "cannot link executable", "cannot locate symbol", "library not found",
                "permission denied", "no such file or directory", "address already in use",
                "file name too long", "connection refused", "could not connect", "cannot open display",
                "nodrv_createwindow", "failed to load", "failed to initialize", "unhandled exception",
                "cannot load", "could not load", "failed to open", "could not open", "failed to connect",
                "dlopen failed", "cannot start", "could not start", "x11drv", "init_peb", "import_dll",
                "device lost", "swapchain", "present failed", "gpu process", "context lost", "failed to create",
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
