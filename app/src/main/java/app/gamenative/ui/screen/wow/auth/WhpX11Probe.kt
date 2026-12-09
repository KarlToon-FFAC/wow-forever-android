package app.gamenative.ui.screen.wow.auth

import android.content.Context
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/** One-shot native Xlib connection gate. Executes only a signed APK asset, not guest login commands. */
internal object WhpX11Probe {
    private fun stage(context: Context): File {
        val file = File(context.filesDir, "whp-x11-probe")
        check(!Files.isSymbolicLink(file.toPath()))
        val tmp = Files.createTempFile(context.filesDir.toPath(), ".x11-probe-", ".tmp").toFile()
        try {
            context.assets.open("whp-guest/x11-probe").use { input ->
                tmp.outputStream().use { input.copyTo(it) }
            }
            check(tmp.length() > 0 && tmp.setExecutable(true, true))
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return file
        } finally { tmp.delete() }
    }

    // Keep the old runtime's /u alias untouched. The versioned full-2 root
    // has its own short namespace, so a normal app upgrade needs no data reset.
    internal fun shortUsr(filesDir: File, guestRoot: File): File {
        val target = File(guestRoot, "usr").canonicalFile
        check(target.isDirectory && target.path.startsWith(guestRoot.canonicalPath + File.separator))
        val link = File(filesDir, "u2")
        if (Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            check(Files.isSymbolicLink(link.toPath()) && Files.isSameFile(link.toPath(), target.toPath())) {
                "WHP full-2 short prefix conflicts with existing path"
            }
        } else {
            Files.createSymbolicLink(link.toPath(), target.toPath())
        }
        return link
    }

    private fun run(probe: File, guest: WhpGuestRoot.Guest, env: Map<String, String>,
                    endpoint: File, label: String, log: WhpSessionLog): Boolean {
        val output = Files.createTempFile(guest.home.toPath(), ".x11-", ".log").toFile()
        var process: Process? = null
        try {
            val builder = ProcessBuilder(probe.absolutePath, endpoint.absolutePath)
                .directory(guest.root).redirectErrorStream(true).redirectOutput(output)
            builder.environment().apply { clear(); putAll(env) }
            val running = builder.start()
            process = running
            val finished = running.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                running.destroyForcibly()
                running.waitFor(2, TimeUnit.SECONDS)
            }
            val text = output.inputStream().use { it.readNBytes(8192).toString(Charsets.UTF_8) }
            for (line in text.lineSequence()) {
                // Probe emits fixed status tokens and integer errno values; raw dlerror remains private.
                if (line.startsWith("X11_PROBE ") && line.matches(Regex("[A-Za-z0-9_.= -]{1,120}"))) {
                    log.event("x11 " + label + " " + line)
                } else {
                    log.output("x11-" + label, line)
                }
            }
            val code = if (finished) running.exitValue() else null
            log.event("x11 probe " + label + " exit=" + code + " timeout=" + !finished)
            return finished && code == 0 && text.lineSequence().any { it == "X11_PROBE XOpenDisplay_ok" }
        } finally {
            if (process?.isAlive == true) process.destroyForcibly()
            output.delete()
        }
    }

    fun selectEnvironment(context: Context, guest: WhpGuestRoot.Guest,
                          env: Map<String, String>, log: WhpSessionLog): Map<String, String> {
        log.event("X11 probe asset stage begin")
        val probe = stage(context)
        log.event("X11 probe asset stage passed; short alias begin")
        val usr = shortUsr(context.filesDir, guest.root)
        log.event("X11 probe full-2 alias ready")
        val endpoint = File(context.filesDir, "w/tmp/.X11-unix/X0")
        val shortTmp = File(usr, "tmp")
        check(shortTmp.absolutePath.toByteArray().size <= 62) { "WHP X11 short TMPDIR exceeds supported length" }
        // Match upstream PREFIX/TMPDIR relationship, but keep UNIX socket names below sockaddr_un limits.
        val aligned = env + mapOf("PREFIX" to usr.absolutePath, "TMPDIR" to shortTmp.absolutePath)
        val extended = aligned + ("LD_LIBRARY_PATH" to listOf(
            File(guest.root, "usr/lib").absolutePath,
            File(guest.wine, "lib/wine/aarch64-unix").absolutePath,
            File(guest.wine, "lib").absolutePath,
            "/system/lib64"
        ).joinToString(":"))
        val profiles = listOf("upstream-short" to aligned, "host-tmp" to env, "extended-libs" to extended)
        for ((label, candidate) in profiles) {
            log.event("X11 probe profile begin " + label)
            if (run(probe, guest, candidate, endpoint, label, log)) {
                log.event("x11 environment selected " + label)
                return candidate
            }
        }
        // Do not launch Battle.net when even a native X11 client cannot establish a display.
        error("WHP X11 connection probe failed; see whp-startup.log")
    }
}
