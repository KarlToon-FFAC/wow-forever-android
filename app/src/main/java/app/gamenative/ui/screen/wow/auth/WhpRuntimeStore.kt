package app.gamenative.ui.screen.wow.auth

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * Candidate staging only. No registration with ContentsManager, no execution, no
 * modifications to active Proton, ImageFS, game files or account data.
 * All bytes come from the build-generated manifest and pinned upstream release.
 */
internal object WhpRuntimeStore {
    private const val ASSET = "whp-port"
    private const val VERSION = "p10-ge34"
    private val relative = Regex("[A-Za-z0-9_.+/-]+")
    private val digest = Regex("[0-9a-f]{64}")

    private fun child(root: File, path: String): File {
        require(relative.matches(path) && !path.startsWith("/") &&
            path.split('/').all { it.isNotEmpty() && it != "." && it != ".." }) { "Unsafe WHP path" }
        var f = root
        for (part in path.split('/')) {
            f = File(f, part)
            check(!Files.isSymbolicLink(f.toPath())) { "WHP path traverses a symlink: $path" }
        }
        check(f.canonicalPath.startsWith(root.canonicalPath + File.separator))
        return f
    }

    private fun verify(file: File, bytes: Long, sha: String) {
        check(digest.matches(sha) && bytes > 0 &&
            Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            file.length() == bytes && OfficialBnetFex.sha(file) == sha) {
            "WHP candidate hash or size mismatch: ${file.name}"
        }
    }

    @Synchronized
    fun prepare(context: Context): File {
        val root = File(context.filesDir, "whp-runtime-port")
        check(root.isDirectory || root.mkdirs())
        check(!Files.isSymbolicLink(root.toPath()))
        val raw = context.assets.open("$ASSET/manifest.json").bufferedReader().use { it.readText() }
        return install(root, raw) { path -> context.assets.open("$ASSET/$path") }
    }

    @Synchronized
    internal fun install(root: File, raw: String, open: (String) -> InputStream): File {
        val manifest = JSONObject(raw)
        check(manifest.getInt("schema") == 1 && manifest.getString("runtime") == VERSION)
        check(manifest.getString("wineVersion") == "proton-10.0-34-arm64ec")
        check(!manifest.getBoolean("launchAllowed")) // deliberate integration gate
        val rows = manifest.getJSONArray("files")
        check(rows.length() > 0)
        val paths = (0 until rows.length()).map { rows.getJSONObject(it).getString("path") }
        check(paths.toSet().size == paths.size && "runtime.wcp" in paths && "manifest.json" !in paths)
        val target = child(root, VERSION)
        if (target.exists()) {
            check(File(target, "manifest.json").readText() == raw) { "Existing WHP candidate differs; preserve it" }
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                verify(child(target, row.getString("path")), row.getLong("bytes"), row.getString("sha256"))
            }
            return target
        }
        val stage = Files.createTempDirectory(root.toPath(), ".whp-stage-").toFile()
        try {
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                val path = row.getString("path")
                val dest = child(stage, path)
                check(dest.parentFile!!.isDirectory || dest.parentFile!!.mkdirs())
                open(path).use { input -> dest.outputStream().use { input.copyTo(it) } }
                verify(dest, row.getLong("bytes"), row.getString("sha256"))
            }
            File(stage, "manifest.json").writeText(raw)
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return target
        } finally {
            if (stage.exists()) stage.deleteRecursively()
        }
    }

    /** Only the two future WHP-specific prefixes are accepted, never the stable or VC1111 prefix. */
    @Synchronized
    fun applyFreshPrefixOverlay(candidate: File, containerId: String, containerDir: File) {
        check(containerId in setOf("wow_forever_whp_official", "wow_forever_whp_browser"))
        check(containerDir.name == "xuser-$containerId") { "WHP overlay requires its own container directory" }
        val prefix = child(containerDir, ".wine")
        check(prefix.isDirectory)
        val marker = child(prefix, ".whp-p10-overlay")
        check(!marker.exists()) { "WHP prefix overlay already applied; preserve existing prefix" }
        val manifest = JSONObject(child(candidate, "manifest.json").readText())
        val rows = manifest.getJSONArray("prefixOverlay")
        // Preflight all sources and destinations before writing anything.
        val work = (0 until rows.length()).map { i ->
            val row = rows.getJSONObject(i)
            val path = row.getString("target")
            check(path in setOf("drive_c/windows/system32/ntdll.dll", "drive_c/windows/system32/user32.dll",
                "drive_c/arm64-vkd3d.dll", "drive_c/arm64-libc++.dll", "drive_c/arm64-libunwind.dll"))
            check(row.getString("path") == "prefix-overlay/$path")
            val source = child(candidate, row.getString("path"))
            verify(source, source.length(), row.getString("sha256"))
            Triple(source, child(prefix, path), row.getString("sha256"))
        }
        check(work.size == 5 && work.map { it.second }.toSet().size == work.size)
        for ((source, target, sha) in work) {
            check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
            val tmp = Files.createTempFile(target.parentFile!!.toPath(), ".whp-overlay-", ".tmp").toFile()
            try {
                source.copyTo(tmp, overwrite = true)
                verify(tmp, source.length(), sha)
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                verify(target, source.length(), sha)
            } finally { tmp.delete() }
        }
        marker.writeText(VERSION)
    }
}
