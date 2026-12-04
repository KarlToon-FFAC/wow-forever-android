package app.gamenative.actionbar

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Installs the portrait navigation addon the same way [GamepadCursorFixAddon] installs its bundle.
 *
 * Every launch replaces `Interface/AddOns/WFP_NavigationAssist` with the APK copy, drops a disabled
 * toc or stale files, and leaves SavedVariables under WTF alone. AzerothGPS is not part of this bundle.
 */
object NavigationAssistAddon {
    const val FOLDER = "WFP_NavigationAssist"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf("WFP_NavigationAssist.toc", "Geometry.lua", "Navigation.lua", "README.txt")

    @Synchronized fun install(context: Context, addons: File): File {
        val dir = install(addons, FILES.associateWith { name ->
            context.assets.open("$ASSET_DIR/$name").use { it.readBytes() }
        })
        NavigationAutoRun.setRequestFile(File(dir, NavigationAutoRun.REQUEST_NAME))
        return dir
    }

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
