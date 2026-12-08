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

    // Android may expose the same user-0 app directory as /data/data and /data/user/0.
    // The socket target itself may not exist after teardown: compare the parent identity,
    // rather than following a dangling endpoint symlink or comparing raw path strings.
    private fun samePrivateEndpoint(actual: File, expected: File): Boolean {
        if (actual.name != expected.name) return false
        val a = actual.parentFile ?: return false
        val b = expected.parentFile ?: return false
        fun androidUserZero(path: String): String =
            if (path.startsWith("/data/data/")) "/data/user/0/" + path.removePrefix("/data/data/") else path
        if (androidUserZero(a.absolutePath) == androidUserZero(b.absolutePath)) return true
        if (androidUserZero(a.canonicalPath) == androidUserZero(b.canonicalPath)) return true
        return runCatching { Files.isSameFile(a.toPath(), b.toPath()) }.getOrDefault(false)
    }

    /** The caller supplies an owned private guest root; neither shared ImageFS nor prefix is modified. */
    @Synchronized
    fun connect(portRoot: File, guestRoot: File, hostRoot: File, trace: (String) -> Unit = {}): Map<String, String> {
        trace("socket validate roots")
        val port = portRoot.canonicalFile
        val guest = guestRoot.canonicalFile
        val host = hostRoot.canonicalFile
        check(portRoot.name == "whp-runtime-port" && port.isDirectory &&
            !Files.isSymbolicLink(portRoot.toPath()))
        check(guest.isDirectory && !Files.isSymbolicLink(guestRoot.toPath()) &&
            guest.path.startsWith(port.path + File.separator))
        check(host.isDirectory && host != guest && !host.path.startsWith(port.path + File.separator))
        trace("socket guest tmp")
        // The upstream archive may ship usr/tmp as a relative in-tree symlink.
        // Resolve only inside this verified private guest; never traverse outside it.
        fun guestTmp(name: String): File {
            val resolved = File(guest, name).canonicalFile
            check(resolved.path.startsWith(guest.path + File.separator)) { "WHP guest tmp escapes root" }
            return privateDir(guest, resolved.relativeTo(guest).invariantSeparatorsPath)
        }
        // Upstream exposes both usr/tmp and the legacy tmp namespace to native clients.
        val tmpDirs = listOf(guestTmp("usr/tmp"), guestTmp("tmp")).distinct()
        trace("socket host tmp")
        val shortTmp = privateDir(host, "tmp")
        // wineserver appends .wine-UID/server-DEV-INODE/socket.
        check(shortTmp.absolutePath.toByteArray().size <= 62) { "WHP temporary socket path too long" }
        trace("socket alias plan")
        val aliases = tmpDirs.flatMap { tmp ->
            endpoints.map { endpoint ->
                check(endpoint.startsWith("/tmp/"))
                val relative = endpoint.removePrefix("/").substringBeforeLast('/')
                val target = File(host, relative)
                check(target.canonicalPath.startsWith(host.path + File.separator))
                File(tmp, target.name) to target
            }
        }.distinctBy { it.first }
        // Validate ALL endpoints before making any changes. Pre-created empty
        // socket directories are normal in ImageFS; never discard real contents.
        for ((link, target) in aliases) {
            trace("socket inspect " + link.name)
            if (!Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) continue
            if (Files.isSymbolicLink(link.toPath())) {
                val oldTarget = File(host.parentFile, "whp-host/tmp/" + target.name)
                val actual = Files.readSymbolicLink(link.toPath())
                val resolved = link.parentFile.toPath().resolve(actual).normalize().toFile()
                val matchesCurrent = samePrivateEndpoint(resolved, target)
                val matchesLegacy = samePrivateEndpoint(resolved, oldTarget)
                trace("socket alias " + link.name + " current=" + matchesCurrent + " legacy=" + matchesLegacy +
                    " dangling=" + !Files.exists(link.toPath()))
                check(matchesCurrent || matchesLegacy) { "Unexpected WHP socket alias: " + link.name }
            } else {
                check(link.isDirectory && link.list()?.isEmpty() == true) { "WHP socket entry not empty: ${link.name}" }
                trace("socket empty directory " + link.name)
            }
        }
        val created = mutableListOf<File>()
        val removedDirs = mutableListOf<File>()
        val replacedLinks = mutableListOf<Pair<File, java.nio.file.Path>>()
        try {
            for ((link, target) in aliases) {
                trace("socket bind " + link.name)
                if (Files.isSymbolicLink(link.toPath())) {
                    val previous = Files.readSymbolicLink(link.toPath())
                    val resolved = link.parentFile.toPath().resolve(previous).normalize().toFile()
                    if (samePrivateEndpoint(resolved, target)) continue
                    Files.delete(link.toPath())
                    replacedLinks.add(link to previous)
                } else if (Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                    // Nonrecursive delete fails safely if anything has appeared in the directory.
                    Files.delete(link.toPath())
                    removedDirs.add(link)
                }
                Files.createSymbolicLink(link.toPath(), target.toPath())
                created.add(link)
            }
        } catch (e: Exception) {
            created.asReversed().forEach { Files.deleteIfExists(it.toPath()) }
            removedDirs.forEach { Files.createDirectory(it.toPath()) }
            replacedLinks.forEach { (link, previous) -> Files.createSymbolicLink(link.toPath(), previous) }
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
