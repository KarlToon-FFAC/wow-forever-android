package app.gamenative.ui.screen.wow.auth

import android.content.Context
import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Native session owner. No global PID enumeration, shared Proton or shell evaluation. */
internal class WhpSessionLauncher(
    private val context: Context,
    private val guest: WhpGuestRoot.Guest,
    initialEnv: Map<String, String>,
    private val args: List<String>,
    private val log: WhpSessionLog,
    private val onExit: (Int) -> Unit,
) : GuestProgramLauncherComponent() {
    private var env = initialEnv
    private val lock = Any()
    private var running = false
    private var censusLines = 0
    private val censusPattern = Regex("[A-Za-z /-]{1,75} [0-9]{1,10} [0-9]{1,10}")
    private val censusFile = File(guest.prefix, "drive_c/whp-bnet-census.log")

    // Bounded numeric-only report produced by our GUI launcher; never export command lines.
    private fun drainCensus() {
        if (!censusFile.isFile || censusFile.length() > 65536L) return
        val lines = runCatching { censusFile.readLines() }.getOrNull() ?: return
        val complete = lines.take(500)
        for (line in complete.drop(censusLines)) {
            if (!censusPattern.matches(line)) break
            log.event("bnet census " + line)
            censusLines++
        }
    }
    private val children = mutableSetOf<Process>()

    private fun spawn(binary: String, argv: List<String>): Process {
        val pb = ProcessBuilder(WhpGuestProcess.command(guest, binary, argv))
            .directory(guest.root).redirectErrorStream(true)
        pb.environment().apply { clear(); putAll(env) }
        log.event("native spawn $binary argc=${argv.size}")
        return pb.start().also { log.drain(binary, it.inputStream); log.event("native spawned $binary") }
    }

    override fun start() {
        synchronized(lock) {
            check(!running)
            fun probe(label: String, probeEnv: Map<String, String>): WhpGuestProcess.Result? {
                log.event("loader probe begin mode=direct profile=" + label)
                return try {
                    val result = WhpGuestProcess.execute(guest, "wine", listOf("--version"), probeEnv, 15)
                    result.output.lineSequence().forEach { log.output("loader", it) }
                    log.versionProbe(label, result.output)
                    log.event("loader probe profile=" + label + " exit=" + result.exitCode +
                        " timeout=" + result.timeout + " wineVersion=" + result.output.contains("wine-", true))
                    result
                } catch (e: java.io.IOException) {
                    log.failure("loader-exec-" + label, e)
                    log.versionProbe(label, e.message.orEmpty())
                    null
                }
            }
            val version = probe("upstream", env)
            if (version == null || version.timeout || version.exitCode != 0 || !version.output.contains("wine-", true)) {
                // Diagnostic only: distinguish preload failures from native ELF/linker failures.
                // Never launch an authenticated game session with hooks silently disabled.
                val minimal = env.filterKeys { it in setOf("HOME", "USER", "WINEPREFIX", "TMPDIR", "PATH", "LD_LIBRARY_PATH", "PREFIX", "WINEDEBUG") }
                probe("without-preload", minimal)
                probe("runtime-library-path", minimal + ("LD_LIBRARY_PATH" to listOf(
                    File(guest.root, "usr/lib").absolutePath,
                    File(guest.wine, "lib/wine/aarch64-unix").absolutePath,
                    File(guest.wine, "lib").absolutePath,
                    "/system/lib64"
                ).joinToString(":")))
                error("WHP Wine loader probe failed; see whp-startup.log")
            }
            // Verify the isolated prefix can execute both the ARM64EC Wine host and its
            // Windows command interpreter before starting any authenticated client.
            val (prefixSmoke, prefixCleanup) = WhpGuestProcess.smoke(guest, env)
            prefixSmoke.output.lineSequence().forEach { log.output("prefix-smoke", it) }
            log.event("private prefix command smoke exit=${prefixSmoke.exitCode} timeout=${prefixSmoke.timeout} cleanup=${prefixCleanup.exitCode}")
            check(WhpGuestProcess.passed(prefixSmoke, prefixCleanup)) {
                "WHP private prefix cmd.exe smoke failed; see whp-startup.log"
            }
            env = WhpX11Probe.selectEnvironment(context, guest, env, log)
            val main = spawn("wine", args)
            running = true
            children.add(main)
            if (args.any { it.endsWith("whp-bnet-launch.exe", true) }) {
                thread(name = "WHP-bnet-census", isDaemon = true) {
                    repeat(95) {
                        Thread.sleep(1000)
                        synchronized(lock) {
                            if (!running) return@thread
                            drainCensus()
                        }
                    }
                }
            }
            thread(name = "WHP-session-monitor", isDaemon = true) {
                var status = -1
                try {
                    status = main.waitFor()
                    log.event("wine main exited status=$status")
                    val waiter = synchronized(lock) {
                        children.remove(main)
                        if (running && status == 0) spawn("wineserver", listOf("-w")).also { children.add(it) }
                        else null
                    }
                    if (waiter != null) {
                        status = waiter.waitFor()
                        synchronized(lock) { children.remove(waiter) }
                    }
                } catch (e: Exception) {
                    log.failure("native monitor", e)
                    status = -1
                } finally {
                    val notify = synchronized(lock) { running }
                    log.event("private native session exit=$status")
                    if (notify) onExit(status)
                }
            }
        }
    }

    override fun stop() {
        synchronized(lock) {
            if (!running) return
            drainCensus()
            running = false
            log.event("private session stop")
            try {
                val killer = spawn("wineserver", listOf("-k"))
                if (!killer.waitFor(5, TimeUnit.SECONDS)) killer.destroyForcibly()
            } finally {
                children.forEach { if (it.isAlive) it.destroyForcibly() }
                children.clear()
            }
        }
    }

    // The WHP candidate keeps its own session running; never pause unrelated Wine processes.
    override fun suspendProcess() {}
    override fun resumeProcess() {}

    override fun execShellCommandDetached(command: String): Boolean {
        val argv = imeArgs(command) ?: return false
        return synchronized(lock) {
            if (!running) return@synchronized false
            try {
                val process = spawn("wine", argv)
                children.add(process)
                thread(isDaemon = true, name = "WHP-ime") {
                    try { process.waitFor() } finally { synchronized(lock) { children.remove(process) } }
                }
                true
            } catch (_: Exception) { false }
        }
    }

    override fun execShellCommand(command: String, includeStderr: Boolean): String {
        val argv = imeArgs(command) ?: return ""
        return synchronized(lock) {
            if (!running) return@synchronized ""
            val result = WhpGuestProcess.execute(guest, "wine", argv, env, 15)
            if (result.timeout) "" else result.output
        }
    }

    companion object {
        internal fun officialDesktopArgs(
            screenSize: String,
            launchTarget: String = "C:\\whp-bnet-launch.exe",
        ): List<String> {
            require(screenSize.matches(Regex("[0-9]{2,5}x[0-9]{2,5}")))
            val target = launchTarget.replace('/', '\\')
            require(target.startsWith("C:\\", ignoreCase = true) &&
                !target.contains('"') && !target.contains('\u0000'))
            val rawDirectory = target.substringBeforeLast('\\', "")
            val directory = if (rawDirectory.endsWith(":")) rawDirectory + "\\" else rawDirectory
            val filename = target.substringAfterLast('\\')
            require(directory.isNotBlank() && filename.isNotBlank() &&
                (filename.endsWith(".exe", true) || filename.endsWith(".bat", true)))
            // Upstream WinHandler /dir expects a directory and a basename, not
            // an absolute C:\\ path in the filename slot.
            return listOf("C:\\windows\\explorer.exe", "/desktop=shell," + screenSize,
                "winhandler.exe", "/dir", directory, filename)
        }

        // Existing IME relay uses only a fixed executable in this prefix. No arbitrary shell.
        internal fun imeArgs(command: String): List<String>? {
            val args = command.trim().split(Regex("\\s+"))
            if (args.size < 2 || args[0] != "wine" ||
                !args[1].equals("C:\\wow-ime\\wow-ime.exe", ignoreCase = true)) return null
            return args.drop(1)
        }
    }
}
