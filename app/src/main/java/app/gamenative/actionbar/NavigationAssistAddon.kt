package app.gamenative.actionbar

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Installs the portrait navigation addon the same way [GamepadCursorFixAddon] installs its bundle.
 *
 * Every launch replaces `Interface/AddOns/WFP_NavigationAssist` with the APK copy and leaves
 * SavedVariables under WTF alone. AzerothGPS is not part of this bundle. The addon is **off by
 * default**: a fresh install (or a previously disabled copy) ends as `.toc.disabled`. A player who
 * already enabled it keeps that choice across APK updates. The 「导航自动奔跑」 control binding stays
 * available so they can turn the feature back on from the addon list.
 */
object NavigationAssistAddon {
    const val FOLDER = "WFP_NavigationAssist"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf("WFP_NavigationAssist.toc", "Geometry.lua", "Navigation.lua", "README.txt")
    private const val TOC = "WFP_NavigationAssist.toc"

    @Synchronized fun install(context: Context, addons: File): File {
        val dir = install(addons, app.gamenative.ui.screen.wow.AddonAssetCache.map(context, ASSET_DIR, FILES))
        NavigationAutoRun.setLogContext(context, addons.parentFile?.parentFile)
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
        // Capture before cleanup removes a leftover `.toc.disabled`.
        val wasEnabled = File(dir, TOC).isFile
        dir.listFiles()?.forEach { entry ->
            if (entry.name !in files || !entry.isFile) {
                if (!entry.deleteRecursively()) throw IOException("无法删除旧文件：${entry.path}")
            }
        }
        for ((name, bytes) in files) write(File(dir, name), bytes)
        // Fresh install or a previously-disabled copy stays off; an enabled copy stays on.
        if (!wasEnabled) disableToc(File(dir, TOC))
        return dir
    }

    /** Renames [toc] to `.toc.disabled` so WoW leaves the addon installed but unloaded. */
    private fun disableToc(toc: File) {
        if (!toc.isFile) return
        val dest = File(toc.parentFile, toc.name + ".disabled")
        if (dest.exists() && !dest.delete()) throw IOException("无法禁用 ${toc.path}")
        if (!toc.renameTo(dest)) throw IOException("无法禁用 ${toc.path}")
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
