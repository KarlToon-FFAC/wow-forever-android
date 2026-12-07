package app.gamenative.ui.screen.wow.auth

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/** Explicit version-only loader test. Cannot execute Battle.net, WoW or a guest command. */
internal object WhpLoaderProbe {
    data class Result(val exitCode: Int?, val timedOut: Boolean, val output: String) {
        val passed: Boolean get() = !timedOut && exitCode == 0 &&
            Regex("(?im)^wine-10\\.").containsMatchIn(output)
    }
    private const val DIR = "whp-loader-probe"
    private val safePath = Regex("(wine|host-lib)/[A-Za-z0-9_.+/-]+")
    internal fun validPath(path: String): Boolean =
        safePath.matches(path) && path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }

    internal fun libraryPath(stage: File): String = listOf(
        File(stage, "host-lib").absolutePath,
        File(stage, "wine/lib/wine/aarch64-unix").absolutePath,
        File(stage, "wine/lib").absolutePath,
        "/system/lib64"
    ).joinToString(":")

    /** Staging is private to this probe, never shared ImageFS or a real container. */
    @Synchronized
    fun run(context: Context, raw: String, open: (String) -> InputStream): Result {
        val manifest = JSONObject(raw)
        check(manifest.getInt("schema") == 1 && manifest.getString("kind") == "wine-version-only")
        val root = File(context.filesDir, DIR)
        check(root.isDirectory || root.mkdirs())
        check(!Files.isSymbolicLink(root.toPath()))
        val stage = Files.createTempDirectory(root.toPath(), ".probe-").toFile()
        var launched: Process? = null
        try {
            val rows = manifest.getJSONArray("files")
            val paths = HashSet<String>()
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val path = row.getString("path")
                check(validPath(path) && paths.add(path)) { "Invalid probe path" }
                val dst = File(stage, path)
                check(dst.parentFile!!.isDirectory || dst.parentFile!!.mkdirs())
                open(path).use { input -> dst.outputStream().use { input.copyTo(it) } }
                check(dst.length() == row.getLong("bytes") &&
                    OfficialBnetFex.sha(dst) == row.getString("sha256")) { "Probe asset mismatch" }
                if (path.startsWith("wine/bin/")) check(dst.setExecutable(true, true))
            }
            check("wine/bin/wine" in paths && "wine/lib/wine/aarch64-unix/ntdll.so" in paths)
            val home = File(stage, "home").apply { check(mkdir()) }
            val tmp = File(stage, "tmp").apply { check(mkdir()) }
            val out = File(stage, "version.log")
            val wine = File(stage, "wine/bin/wine")
            val builder = ProcessBuilder("/system/bin/linker64", wine.absolutePath, "--version")
                .directory(stage).redirectErrorStream(true).redirectOutput(out)
            builder.environment().apply {
                clear()
                put("HOME", home.absolutePath)
                put("TMPDIR", tmp.absolutePath)
                put("WINEPREFIX", File(home, ".wine").absolutePath)
                put("PATH", File(stage, "wine/bin").absolutePath + ":/system/bin")
                put("LD_LIBRARY_PATH", libraryPath(stage))
                put("WINEDEBUG", "-all")
            }
            val process = builder.start()
            launched = process
            val finished = try { process.waitFor(15, TimeUnit.SECONDS) }
                finally { if (process.isAlive) { process.destroyForcibly(); process.waitFor(3, TimeUnit.SECONDS) } }
            check(!process.isAlive) { "Probe process did not terminate" }
            val output = out.inputStream().use { input ->
                val b = ByteArray(8192); val n = input.read(b)
                if (n <= 0) "" else String(b, 0, n, Charsets.UTF_8)
            }
            val result = Result(if (finished) process.exitValue() else null, !finished, output)
            val report = JSONObject().put("passed", result.passed).put("timeout", result.timedOut)
                .put("exitCode", result.exitCode ?: JSONObject.NULL).put("output", output)
            val reportTmp = Files.createTempFile(root.toPath(), ".report-", ".tmp").toFile()
            reportTmp.writeText(report.toString(2))
            Files.move(reportTmp.toPath(), File(root, "last-result.json").toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return result
        } finally {
            if (launched?.isAlive != true) stage.deleteRecursively()
        }
    }
}
