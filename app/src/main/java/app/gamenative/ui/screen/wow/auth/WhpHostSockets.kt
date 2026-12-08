package app.gamenative.ui.screen.wow.auth

import com.winlator.xconnector.UnixSocketConfig
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** Private WHP guest path adapter. Does not start, replace or stop host socket servers. */
internal object WhpHostSockets {
    private val endpoints = listOf(
        UnixSocketConfig.XSERVER_PATH, UnixSocketConfig.SYSVSHM_SERVER_PATH,
        UnixSocketConfig.ALSA_SERVER_PATH, UnixSocketConfig.PULSE_SERVER_PATH
    )

    private fun privateDir(root: File, name: String): File {
        var dir = root
        for (part in name.split('/')) {
            require(part.isNotEmpty() && part != "." && part != "..")
            dir = File(dir, part)
            check(!Files.isSymbolicLink(dir.toPath())) { "Private socket path is a symlink" }
            check(dir.isDirectory || dir.mkdir())
        }
        check(dir.canonicalPath.startsWith(root.canonicalPath + File.separator))
        return dir
    }

    /** The caller supplies an owned private guest root; neither shared ImageFS nor prefix is modified. */
    @Synchronized
    fun connect(portRoot: File, guestRoot: File, hostRoot: File): Map<String, String> {
        val port = portRoot.canonicalFile
        val guest = guestRoot.canonicalFile
        val host = hostRoot.canonicalFile
        check(portRoot.name == "whp-runtime-port" && port.isDirectory &&
            !Files.isSymbolicLink(portRoot.toPath()))
        check(guest.isDirectory && !Files.isSymbolicLink(guestRoot.toPath()) &&
            guest.path.startsWith(port.path + File.separator))
        check(host.isDirectory && host != guest && !host.path.startsWith(port.path + File.separator))
        val tmp = privateDir(guest, "usr/tmp")
        val shortTmp = privateDir(host, "tmp")
        // wineserver appends .wine-UID/server-DEV-INODE/socket.
        check(shortTmp.absolutePath.toByteArray().size <= 62) { "WHP temporary socket path too long" }
        val aliases = endpoints.map { endpoint ->
            check(endpoint.startsWith("/tmp/"))
            val relative = endpoint.removePrefix("/").substringBeforeLast('/')
            val target = File(host, relative)
            check(target.canonicalPath.startsWith(host.path + File.separator))
            File(tmp, target.name) to target
        }.distinctBy { it.first }
        for ((link, target) in aliases) {
            if (Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                check(Files.isSymbolicLink(link.toPath())) { "WHP socket directory already exists: ${link.name}" }
                val oldTarget = File(host.parentFile, "whp-host/tmp/${target.name}").absolutePath
                val actual = Files.readSymbolicLink(link.toPath()).toString()
                check(actual == target.absolutePath || actual == oldTarget) { "Unexpected WHP socket alias" }
            }
        }
        val created = mutableListOf<File>()
        try {
            for ((link, target) in aliases) {
                if (Files.isSymbolicLink(link.toPath()) && Files.readSymbolicLink(link.toPath()).toString() != target.absolutePath) {
                    Files.delete(link.toPath())
                }
                if (!Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    Files.createSymbolicLink(link.toPath(), target.toPath())
                    created += link
                }
            }
        } catch (e: Exception) {
            created.asReversed().forEach { Files.deleteIfExists(it.toPath()) }
            throw e
        }
        fun hostEndpoint(path: String) = File(host, path.removePrefix("/")).absolutePath
        return mapOf(
            "DISPLAY" to ":0",
            "TMPDIR" to shortTmp.absolutePath,
            "ANDROID_SYSVSHM_SERVER" to hostEndpoint(UnixSocketConfig.SYSVSHM_SERVER_PATH),
            "ANDROID_ALSA_SERVER" to hostEndpoint(UnixSocketConfig.ALSA_SERVER_PATH),
            "PULSE_SERVER" to hostEndpoint(UnixSocketConfig.PULSE_SERVER_PATH),
        )
    }
}
