package app.gamenative.actionbar

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Bundles the MIT-licensed "Gamepad Cursor Fix" add-on by digsdyscoria (CurseForge project 1788574).
 *
 * Every launch replaces `Interface/AddOns/GamepadCursorFix` with the bundled copy: any file the bundle does not ship
 * (older versions, a doubled `GamepadCursorFix/GamepadCursorFix` folder, a `.toc.disabled`) is removed, and a folder
 * that differs only in letter case is renamed or replaced, because Wine resolves add-on folders case-insensitively.
 * Saved settings live in `WTF/.../SavedVariables/GamepadCursorFix.lua`, outside this folder, and are kept.
 */
object GamepadCursorFixAddon {
    const val FOLDER = "GamepadCursorFix"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf("GamepadCursorFix.toc", "GamepadCursorFix.lua", "README.txt", "LICENSE.txt")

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
        return dir
    }

    private fun adoptCaseVariants(addons: File, dir: File) {
        val variants = addons.listFiles()?.filter { it.name != FOLDER && it.name.equals(FOLDER, ignoreCase = true) }.orEmpty()
        for (variant in variants) {
            // On a case-insensitive volume the variant *is* `dir`; move it aside first so it can be renamed back.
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
