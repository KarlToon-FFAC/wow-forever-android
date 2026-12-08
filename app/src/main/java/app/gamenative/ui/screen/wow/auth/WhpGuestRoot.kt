package app.gamenative.ui.screen.wow.auth

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.json.JSONObject

/** Private WHP image and prefix installer. No ImageFs singleton or shared Proton access. */
internal object WhpGuestRoot {
    private const val VERSION = "p10-ge34-full-2"
    private const val WINE = "opt/proton-10.0-34-arm64ec"
    enum class Mode(val id: String) {
        OFFICIAL("wow_forever_whp_official"), BROWSER("wow_forever_whp_browser")
    }
    data class Guest(val root: File, val home: File, val wine: File) {
        val prefix: File get() = File(home, ".wine")
    }

    private fun safeChild(root: File, name: String): File {
        require(name.isNotEmpty() && !name.startsWith("/") && !name.contains('\\') &&
            !name.contains('\u0000') && name.split('/').all { it.isNotEmpty() && it != "." && it != ".." })
        var cursor = root
        for (part in name.split('/')) {
            cursor = File(cursor, part)
            check(!Files.isSymbolicLink(cursor.toPath())) { "Archive traverses symlink: $name" }
        }
        check(cursor.canonicalPath.startsWith(root.canonicalPath + File.separator))
        return cursor
    }

    /** Fresh empty destination only. Relative in-tree links are created after regular entries. */
    internal fun extract(input: InputStream, dest: File) {
        check(dest.isDirectory && !Files.isSymbolicLink(dest.toPath()) && dest.listFiles()!!.isEmpty())
        val seen = HashSet<String>()
        val links = mutableListOf<Pair<File, String>>()
        ZstdCompressorInputStream(input).use { compressed ->
            TarArchiveInputStream(compressed).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    val name = entry.name.removeSuffix("/")
                    check(seen.add(name)) { "Duplicate entry: $name" }
                    val target = safeChild(dest, name)
                    check(tar.canReadEntryData(entry))
                    if (entry.isDirectory) {
                        check(target.isDirectory || target.mkdirs())
                    } else {
                        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
                        check(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS))
                        if (entry.isSymbolicLink) {
                            val link = entry.linkName
                            check(link.isNotEmpty() && !link.startsWith("/") && !link.contains('\\'))
                            val resolved = target.parentFile!!.toPath().resolve(Paths.get(link)).normalize()
                            check(resolved.startsWith(dest.toPath()) && resolved != dest.toPath())
                            links.add(target to link)
                        } else {
                            check(entry.isFile && !entry.isLink) { "Unsupported entry: $name" }
                            target.outputStream().use { out -> check(tar.copyTo(out) == entry.size) }
                            if ((entry.mode and 73) != 0) check(target.setExecutable(true, true))
                        }
                    }
                }
            }
        }
        for ((target, link) in links) {
            check(!Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) { "Link ancestor collision" }
            Files.createSymbolicLink(target.toPath(), Paths.get(link))
        }
    }

    private fun verifyBundle(bundle: File, raw: String): Map<String, File> {
        val m = JSONObject(raw)
        check(m.getInt("schema") == 1 && m.getString("runtime") == VERSION &&
            m.getString("winePath") == WINE && m.getBoolean("launchAllowed") &&
            !m.optBoolean("deviceVerified", true))
        val rows = m.getJSONArray("files")
        val files = HashMap<String, File>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val name = row.getString("path")
            check(name in setOf("guest.tzst", "prefix.tzst") && name !in files)
            val file = safeChild(bundle, name)
            check(file.isFile && file.length() > 0 && file.length() == row.getLong("bytes") &&
                OfficialBnetFex.sha(file) == row.getString("sha256")) { "Bundle mismatch: $name" }
            files[name] = file
        }
        check(files.size == 2)
        return files
    }

    @Synchronized
    fun install(portRoot: File, bundle: File, mode: Mode): Guest {
        check(portRoot.name == "whp-runtime-port" && portRoot.isDirectory &&
            !Files.isSymbolicLink(portRoot.toPath()))
        check(bundle.isDirectory && !Files.isSymbolicLink(bundle.toPath()))
        val raw = safeChild(bundle, "manifest.json").readText()
        val files = verifyBundle(bundle, raw)
        val root = safeChild(portRoot, "guest-$VERSION")
        val marker = safeChild(portRoot, "guest-$VERSION.json")
        if (!root.exists()) {
            check(!marker.exists())
            val stage = Files.createTempDirectory(portRoot.toPath(), ".guest-").toFile()
            try {
                files.getValue("guest.tzst").inputStream().use { extract(it, stage) }
                check(safeChild(stage, "$WINE/bin/wine").isFile)
                check(safeChild(stage, "$WINE/bin/wineserver").isFile)
                check(safeChild(stage, "usr/lib").isDirectory)
                check(safeChild(stage, "usr/bin/env").isFile)
                check(safeChild(stage, "usr/bin/cat").isFile)
                check(safeChild(stage, "bin/cat").isFile)
                check(safeChild(stage, "usr/bin/lscpu").isFile)
                check(safeChild(stage, "usr/lib/alsa-lib/libasound_module_pcm_android_aserver.so").isFile)
                Files.move(stage.toPath(), root.toPath(), StandardCopyOption.ATOMIC_MOVE)
                marker.writeText(raw)
            } finally { if (stage.exists()) stage.deleteRecursively() }
        }
        check(marker.isFile && marker.readText() == raw) { "Existing guest differs; preserve it" }
        val homes = safeChild(root, "home")
        check(homes.isDirectory || homes.mkdirs())
        val home = safeChild(homes, "xuser-${mode.id}")
        if (!home.exists()) {
            val stage = Files.createTempDirectory(homes.toPath(), ".prefix-").toFile()
            try {
                files.getValue("prefix.tzst").inputStream().use { extract(it, stage) }
                val prefix = safeChild(stage, ".wine")
                check(safeChild(prefix, "drive_c/windows/system32/ntdll.dll").isFile)
                val drives = safeChild(prefix, "dosdevices")
                check(drives.isDirectory || drives.mkdirs())
                val c = File(drives, "c:")
                check(!Files.exists(c.toPath(), LinkOption.NOFOLLOW_LINKS))
                Files.createSymbolicLink(c.toPath(), Paths.get("../drive_c"))
                // WHP maps Z: to this private guest root, never to Android /.
                val z = File(drives, "z:")
                check(!Files.exists(z.toPath(), LinkOption.NOFOLLOW_LINKS))
                Files.createSymbolicLink(z.toPath(), root.canonicalFile.toPath())
                check(safeChild(prefix, "drive_c/windows/winhandler-lite.exe").isFile)
                check(safeChild(prefix, "drive_c/windows/explorer.exe").isFile)
                check(
                    safeChild(prefix, "drive_c/windows/winhandler.exe").isFile ||
                        safeChild(prefix, "drive_c/windows/system32/winhandler.exe").isFile,
                )
                File(stage, ".whp-runtime").writeText(VERSION)
                Files.move(stage.toPath(), home.toPath(), StandardCopyOption.ATOMIC_MOVE)
            } finally { if (stage.exists()) stage.deleteRecursively() }
        }
        check(safeChild(home, ".whp-runtime").readText() == VERSION)
        return Guest(root, home, safeChild(root, WINE))
    }

    /** Explicit existing game path only; never copy, update or delete the mapped game. */
    @Synchronized
    fun mapGame(guest: Guest, game: File) {
        check(game.isDirectory && !Files.isSymbolicLink(game.toPath()))
        val link = File(safeChild(guest.prefix, "dosdevices"), "g:")
        val target = game.canonicalFile.toPath()
        if (Files.exists(link.toPath(), LinkOption.NOFOLLOW_LINKS)) {
            check(Files.isSymbolicLink(link.toPath()) && Files.readSymbolicLink(link.toPath()) == target)
        } else Files.createSymbolicLink(link.toPath(), target)
    }
}
