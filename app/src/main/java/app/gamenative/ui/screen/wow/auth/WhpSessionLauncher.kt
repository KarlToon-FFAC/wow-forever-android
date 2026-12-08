package app.gamenative.ui.screen.wow.auth

import com.winlator.xenvironment.components.GuestProgramLauncherComponent
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Native session owner. No global PID enumeration, shared Proton or shell evaluation. */
internal class WhpSessionLauncher(
    private val guest: WhpGuestRoot.Guest,
    private val env: Map<String, String>,
    private val args: List<String>,
    private val log: WhpSessionLog,
    private val onExit: (Int) -> Unit,
) : GuestProgramLauncherComponent() {
    private val lock = Any()
    private var running = false
    private val children = mutableSetOf<Process>()

    private fun spawn(binary: String, argv: List<String>): Process {
        check(binary == "wine" || binary == "wineserver")
        val executable = File(guest.wine, "bin/$binary")
        check(executable.isFile && executable.canonicalPath.startsWith(guest.wine.canonicalPath + File.separator))
        val pb = ProcessBuilder(listOf("/system/bin/linker64", executable.absolutePath) + argv)
            .directory(guest.home).redirectErrorStream(true)
        pb.environment().apply { clear(); putAll(env) }
        log.event("native spawn $binary argc=${argv.size}")
        return pb.start().also { log.drain(binary, it.inputStream); log.event("native spawned $binary") }
    }

    override fun start() {
        synchronized(lock) {
            check(!running)
            log.event("loader probe begin")
            val version = WhpGuestProcess.execute(guest, "wine", listOf("--version"), env, 15)
            version.output.lineSequence().forEach { log.output("loader", it) }
            log.event("loader probe exit=${version.exitCode} timeout=${version.timeout} wineVersion=${version.output.contains("wine-", true)}")
            check(!version.timeout && version.exitCode == 0) { "WHP Wine loader probe failed; see whp-startup.log" }
            val main = spawn("wine", args)
            running = true
            children.add(main)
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
        // Existing IME relay uses only a fixed executable in this prefix. No arbitrary shell.
        internal fun imeArgs(command: String): List<String>? {
            val args = command.trim().split(Regex("\\s+"))
            if (args.size < 2 || args[0] != "wine" ||
                !args[1].equals("C:\\wow-ime\\wow-ime.exe", ignoreCase = true)) return null
            return args.drop(1)
        }
    }
}
