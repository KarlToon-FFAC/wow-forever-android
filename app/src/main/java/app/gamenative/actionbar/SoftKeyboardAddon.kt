package app.gamenative.actionbar

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Bundled addon that paints [SoftKeyboardFocusWire] when an EditBox has focus so the launcher
 * can open the Android soft keyboard automatically.
 *
 * Enabled by default (unlike navigation assist). SavedVariables are not used.
 */
object SoftKeyboardAddon {
    const val FOLDER = "WFP_SoftKeyboard"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf("WFP_SoftKeyboard.toc", "SoftKeyboard.lua", "README.txt")

    @Synchronized fun install(context: Context, addons: File): File =
        install(addons, FILES.associateWith { name -> context.assets.open("$ASSET_DIR/$name").use { it.readBytes() } })

    @Synchronized internal fun install(addons: File, files: Map<String, ByteArray>): File {
        require(files.isNotEmpty() && files.keys.all { it.isNotBlank() && '/' !in it && '\\' !in it && it != "." && it != ".." })
        if (!addons.isDirectory && !addons.mkdirs()) throw IOException("无法创建插件目录：${addons.path}")
        val dir = File(addons, FOLDER)
        adoptCaseVariants(addons, dir)
        if (dir.exists() && !dir.isDirectory && !dir.delete()) throw IOException("无法替换 ${dir.path}")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建插件目录：${dir.path}")
        dir.listFiles()?.forEach { entry ->
            if (entry.name !in files || !entry.isFile) {
                if (!entry.deleteRecursively()) throw IOException("无法删除旧文件：${entry.path}")
            }
        }
        for ((name, bytes) in files) write(File(dir, name), bytes)
        // Re-enable if a previous APK left it disabled.
        val disabled = File(dir, "WFP_SoftKeyboard.toc.disabled")
        val toc = File(dir, "WFP_SoftKeyboard.toc")
        if (disabled.isFile && !toc.exists()) {
            if (!disabled.renameTo(toc)) throw IOException("无法启用 ${disabled.path}")
        }
        return dir
    }

    private fun adoptCaseVariants(addons: File, dir: File) {
        val variants = addons.listFiles()?.filter { it.name != FOLDER && it.name.equals(FOLDER, ignoreCase = true) }.orEmpty()
        for (variant in variants) {
            val aside = File(addons, ".$FOLDER-${System.nanoTime()}.old")
            if (!variant.renameTo(aside)) {
                if (!variant.deleteRecursively()) throw IOException("无法替换 ${variant.path}")
                continue
            }
            if (dir.exists() || !aside.renameTo(dir)) {
                if (!aside.deleteRecursively()) throw IOException("无法删除旧插件目录：${aside.path}")
            }
        }
    }

    private fun write(target: File, bytes: ByteArray) {
        if (target.isFile && runCatching { target.readBytes().contentEquals(bytes) }.getOrDefault(false)) return
        val temp = File(target.parentFile, ".${target.name}.tmp")
        temp.writeBytes(bytes)
        if (target.exists() && !target.delete()) { temp.delete(); throw IOException("无法覆盖 ${target.path}") }
        if (!temp.renameTo(target)) { temp.delete(); throw IOException("无法写入 ${target.path}") }
    }
}
