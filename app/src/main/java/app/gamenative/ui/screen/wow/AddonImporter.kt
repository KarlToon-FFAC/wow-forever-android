package app.gamenative.ui.screen.wow

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

internal object AddonImporter {
    private val flavorSuffix = Regex("[_-](Forever|Mainline|Classic|Vanilla|TBC|BCC|Wrath|WOTLKC|Cata|Mists|MoP|Titan|Standard)$", RegexOption.IGNORE_CASE)

    private fun normalized(raw: String): String {
        val name = raw.replace('\\', '/')
        val parts = name.split('/')
        if (name.startsWith('/') || ':' in name || '\u0000' in name || ".." in parts) throw IOException("ZIP 路径无效：$raw")
        return parts.filter { it.isNotEmpty() && it != "." }.joinToString("/")
    }

    internal fun moduleName(stem: String) = stem.replace(flavorSuffix, "")

    /** Decide from all sibling manifests together so archive entry order cannot change the installed folder. */
    private fun addonName(dir: String, tocs: List<String>): String {
        val names = tocs.map { moduleName(it.substringAfterLast('/').dropLast(4)) }.distinctBy { it.lowercase(Locale.ROOT) }
        val folder = dir.substringAfterLast('/')
        val name = names.singleOrNull() ?: names.firstOrNull { it.equals(folder, true) }
            ?: throw IOException("同一目录有多个独立插件清单：${tocs.joinToString()}")
        if (name.isBlank() || name.startsWith('.')) throw IOException("插件目录名无效：$name")
        return name
    }

    @Synchronized
    fun install(zip: File, addonsDir: File): List<String> = ZipFile(zip).use { archive ->
        val files = archive.entries().asSequence().filterNot { it.isDirectory }.map { normalized(it.name) to it }
            .filter { (name, _) -> name.isNotEmpty() && "__MACOSX" !in name.split('/') && !name.substringAfterLast('/').startsWith("._") }
            .toList()
        val dirs = files.map { it.first }.filter { it.endsWith(".toc", true) }.groupBy { it.substringBeforeLast('/', "") }
        val roots = dirs.filterKeys { dir -> dirs.keys.none { it != dir && (it.isEmpty() || dir.startsWith("$it/")) } }
            .mapValues { (dir, tocs) -> addonName(dir, tocs) }
        if (roots.isEmpty()) throw IOException("ZIP 里找不到插件清单（.toc），请选插件发布包。")
        if (roots.values.distinctBy { it.lowercase(Locale.ROOT) }.size != roots.size) throw IOException("ZIP 内有重名的插件目录")

        addonsDir.mkdirs()
        val base = addonsDir.canonicalFile
        val stage = Files.createTempDirectory(base.toPath(), ".addon-install-").toFile()
        val incoming = File(stage, "new")
        val backups = File(stage, "old")
        val moved = mutableListOf<Pair<File, File>>()
        val installed = mutableListOf<File>()
        var cleanup = true
        try {
            for ((dir, name) in roots) {
                val target = File(incoming, name)
                val prefix = if (dir.isEmpty()) "" else "$dir/"
                for ((path, entry) in files) {
                    if (!path.startsWith(prefix)) continue
                    val out = File(target, path.removePrefix(prefix))
                    out.parentFile?.mkdirs()
                    if (!out.createNewFile()) throw IOException("ZIP 有重复文件：$path")
                    val crc = CRC32()
                    CheckedInputStream(archive.getInputStream(entry), crc).use { input -> out.outputStream().use { input.copyTo(it) } }
                    if ((entry.size >= 0 && out.length() != entry.size) || (entry.crc >= 0 && crc.value != entry.crc)) throw IOException("解压不完整：$path")
                }
            }
            backups.mkdir()
            for (name in roots.values) {
                val dest = File(base, name)
                val existing = base.listFiles().orEmpty().filter { it.name.equals(name, true) }
                if (existing.size > 1) throw IOException("已有多个同名插件目录：$name")
                val old = existing.singleOrNull()
                if (old != null) {
                    val saved = File(backups, old.name)
                    if (old.canonicalFile != old || !old.isDirectory || !old.renameTo(saved)) throw IOException("无法替换插件：$name")
                    moved += old to saved
                }
                if (!File(incoming, name).renameTo(dest)) throw IOException("无法安装插件：$name")
                installed += dest
            }
            roots.values.sorted()
        } catch (error: Exception) {
            installed.asReversed().forEach { it.deleteRecursively() }
            moved.asReversed().forEach { (old, saved) ->
                if (!saved.renameTo(old)) cleanup = false
            }
            if (!cleanup) throw IOException("旧插件备份保存在 ${backups.path}", error)
            throw error
        } finally {
            if (cleanup) stage.deleteRecursively()
        }
    }
}
