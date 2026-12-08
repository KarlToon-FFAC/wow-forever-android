package app.gamenative.ui.screen.wow.auth

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** Explicit native execution using only the matched private WHP ImageFS and Wine prefix. */
internal object WhpGuestProcess {
    data class Result(val exitCode: Int?, val timeout: Boolean, val output: String)
    private const val SENTINEL = "WHP_PREFIX_READY"
    private const val WINE = "opt/proton-10.0-34-arm64ec"

    internal fun environment(guest: WhpGuestRoot.Guest, socketEnv: Map<String, String> = emptyMap()): Map<String, String> {
        val root = guest.root.canonicalFile
        val home = guest.home.canonicalFile
        val wine = guest.wine.canonicalFile
        check(wine == File(root, WINE).canonicalFile && home.parentFile == File(root, "home").canonicalFile)
        check(guest.prefix.isDirectory && !Files.isSymbolicLink(guest.prefix.toPath()))
        fun p(name: String) = File(root, name).absolutePath
        val tmp = File(home, ".whp-tmp")
        check(!Files.isSymbolicLink(tmp.toPath()) && (tmp.isDirectory || tmp.mkdirs()))
        val env = linkedMapOf(
            "HOME" to home.absolutePath, "USER" to "xuser", "WINEPREFIX" to guest.prefix.absolutePath,
            "TMPDIR" to tmp.absolutePath, "PATH" to wine.absolutePath + "/bin:" + p("usr/bin") + ":/system/bin",
            "LD_LIBRARY_PATH" to p("usr/lib") + ":/system/lib64",
            "PREFIX" to p("usr"), "XDG_DATA_DIRS" to p("usr/share"), "XDG_CONFIG_DIRS" to p("usr/etc/xdg"),
            "FONTCONFIG_PATH" to p("usr/etc/fonts"), "GST_PLUGIN_PATH" to p("usr/lib/gstreamer-1.0"),
            "VK_LAYER_PATH" to p("usr/share/vulkan/implicit_layer.d") + ":" + p("usr/share/vulkan/explicit_layer.d"),
            "WRAPPER_LAYER_PATH" to p("usr/lib"), "WRAPPER_CACHE_PATH" to p("usr/var/cache"),
            "ALSA_CONFIG_PATH" to p("usr/share/alsa/alsa.conf") + ":" + p("usr/etc/alsa/conf.d/android_aserver.conf"),
            "ALSA_PLUGIN_DIR" to p("usr/lib/alsa-lib"), "OPENSSL_CONF" to p("usr/etc/tls/openssl.cnf"),
            "SSL_CERT_FILE" to p("usr/etc/tls/cert.pem"), "SSL_CERT_DIR" to p("usr/etc/tls/certs"),
            "WINE_NO_DUPLICATE_EXPLORER" to "1", "WINE_DISABLE_FULLSCREEN_HACK" to "1",
            "WINE_NEW_NDIS" to "1", "WINE_X11FORCEGLX" to "1", "WINE_GST_NO_GL" to "1",
            "GST_PLUGIN_FEATURE_RANK" to "ximagesink:3000", "SteamGameId" to "0",
            "PROTON_AUDIO_CONVERT" to "0", "PROTON_VIDEO_CONVERT" to "0", "PROTON_DEMUX" to "0",
            "HODLL" to "libwow64fex.dll", "WINEDEBUG" to "-all"
        )
        val preload = listOf("libandroid-sysvshm.so", "libfakeinput.so").map { File(root, "usr/lib/$it") }
            .filter { it.isFile }.joinToString(":") { it.absolutePath }
        if (preload.isNotEmpty()) env["LD_PRELOAD"] = preload
        if (File(root, "dev/input").isDirectory) env["FAKE_EVDEV_DIR"] = p("dev/input")
        check(socketEnv.keys.all { it in setOf("DISPLAY", "TMPDIR", "ANDROID_SYSVSHM_SERVER", "ANDROID_ALSA_SERVER", "PULSE_SERVER") })
        env.putAll(socketEnv)
        return env
    }

    /** Match pinned upstream direct ARM64EC execution; do not use linker64 as argv[0]. */
    internal fun command(guest: WhpGuestRoot.Guest, binary: String, args: List<String>): List<String> {
        check(binary == "wine" || binary == "wineserver")
        val executable = File(guest.wine, "bin/$binary")
        check(executable.isFile && executable.canonicalPath.startsWith(guest.wine.canonicalPath + File.separator))
        check(executable.canExecute()) { "Private Wine binary not executable: $binary" }
        return listOf(executable.absolutePath) + args
    }

    internal fun execute(guest: WhpGuestRoot.Guest, binary: String, args: List<String>,
                        env: Map<String, String>, seconds: Long): Result {
        val argv = command(guest, binary, args)
        val log = Files.createTempFile(guest.home.toPath(), ".native-", ".log").toFile()
        var process: Process? = null
        try {
            val builder = ProcessBuilder(argv).directory(guest.root).redirectErrorStream(true).redirectOutput(log)
            builder.environment().apply { clear(); putAll(env) }
            val running = builder.start()
            process = running
            val finished = running.waitFor(seconds, TimeUnit.SECONDS)
            if (!finished) {
                running.destroyForcibly()
                check(running.waitFor(3, TimeUnit.SECONDS)) { "WHP process still alive" }
            }
            val output = log.inputStream().use { it.readNBytes(32768).toString(Charsets.UTF_8) }
            return Result(if (finished) running.exitValue() else null, !finished, output)
        } finally {
            if (process?.isAlive == true) process.destroyForcibly()
            log.delete()
        }
    }

    /** Smoke only; not authentication, graphics or a production launch path. */
    @Synchronized
    fun smoke(
        guest: WhpGuestRoot.Guest,
        env: Map<String, String> = environment(guest),
    ): Pair<Result, Result> {
        val result: Result
        val cleanup: Result
        try {
            result = execute(guest, "wine", listOf("cmd.exe", "/d", "/c", "echo", SENTINEL), env, 90)
        } finally {
            // Scope wineserver -k to this exact private prefix, never global PID enumeration.
            cleanup = execute(guest, "wineserver", listOf("-k"), env, 10)
        }
        return result to cleanup
    }

    internal fun passed(result: Result, cleanup: Result): Boolean =
        !result.timeout && result.exitCode == 0 && result.output.lineSequence().any { it.trim() == SENTINEL } &&
            !cleanup.timeout && cleanup.exitCode == 0
}
