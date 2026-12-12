package app.gamenative.actionbar

import android.content.Context
import app.gamenative.ui.screen.wow.AddonAssetCache
import java.io.File
import java.io.IOException

/**
 * Installs the portrait navigation addon and its 38 on-demand `WFP_NavObs_*` obstacle packs the
 * same way [GamepadCursorFixAddon] installs its bundle.
 *
 * Every launch replaces `Interface/AddOns/WFP_NavigationAssist` and the companion `WFP_NavObs_*`
 * folders with the APK copy while leaving SavedVariables under WTF alone. AzerothGPS is not part
 * of this bundle. The addon is **off by default**: a fresh install (or a previously disabled copy)
 * ends as `.toc.disabled` (along with every companion pack). A player who already enabled it keeps
 * that choice across APK updates, and all companion packs sync their `.toc` / `.toc.disabled`
 * state to `WFP_NavigationAssist`. The 「导航自动奔跑」 control binding stays available so they
 * can turn the feature back on from the addon list.
 */
object NavigationAssistAddon {
    const val FOLDER = "WFP_NavigationAssist"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf(
        "WFP_NavigationAssist.toc",
        "Geometry.lua",
        "Obstacles.lua",
        "Navigation.lua",
        "README.txt",
    )
    private const val TOC = "WFP_NavigationAssist.toc"
    private const val PACK_PREFIX = "WFP_NavObs_"
    internal val PACKS = listOf(
        "WFP_NavObs_0_3_3",
        "WFP_NavObs_0_3_4",
        "WFP_NavObs_0_3_5",
        "WFP_NavObs_0_3_6",
        "WFP_NavObs_0_3_7",
        "WFP_NavObs_0_4_2",
        "WFP_NavObs_0_4_3",
        "WFP_NavObs_0_4_4",
        "WFP_NavObs_0_4_5",
        "WFP_NavObs_0_4_6",
        "WFP_NavObs_0_4_7",
        "WFP_NavObs_0_5_2",
        "WFP_NavObs_0_5_3",
        "WFP_NavObs_0_5_4",
        "WFP_NavObs_0_5_5",
        "WFP_NavObs_0_5_6",
        "WFP_NavObs_1_0_0",
        "WFP_NavObs_1_3_1",
        "WFP_NavObs_1_3_2",
        "WFP_NavObs_1_3_3",
        "WFP_NavObs_1_3_4",
        "WFP_NavObs_1_3_5",
        "WFP_NavObs_1_3_6",
        "WFP_NavObs_1_4_1",
        "WFP_NavObs_1_4_2",
        "WFP_NavObs_1_4_3",
        "WFP_NavObs_1_4_4",
        "WFP_NavObs_1_4_5",
        "WFP_NavObs_1_4_6",
        "WFP_NavObs_1_5_1",
        "WFP_NavObs_1_5_2",
        "WFP_NavObs_1_5_3",
        "WFP_NavObs_1_5_4",
        "WFP_NavObs_1_5_5",
        "WFP_NavObs_1_5_6",
        "WFP_NavObs_1_6_2",
        "WFP_NavObs_2991_3_2",
        "WFP_NavObs_2991_3_3",
    )
    private val PACK_SET_LOWER = PACKS.mapTo(HashSet(PACKS.size)) { it.lowercase() }

    @Synchronized fun install(context: Context, addons: File): File {
        val dir = install(addons, AddonAssetCache.map(context, ASSET_DIR, FILES))
        val enabled = File(dir, TOC).isFile
        cleanupStalePacks(addons)
        for (pack in PACKS) {
            val packFiles = AddonAssetCache.map(context, "bundled-addons/$pack", listOf("$pack.toc", "Data.lua"))
            installPack(addons, pack, packFiles, enabled)
        }
        NavigationAutoRun.setLogContext(context, addons.parentFile?.parentFile)
        NavigationAutoRun.setRequestFile(File(dir, NavigationAutoRun.REQUEST_NAME))
        return dir
    }

    @Synchronized internal fun install(addons: File, files: Map<String, ByteArray>): File {
        require(files.isNotEmpty() && files.keys.all { it.isNotBlank() && '/' !in it && '\\' !in it && it != "." && it != ".." })
        if (!addons.isDirectory && !addons.mkdirs()) throw IOException("无法创建插件目录：${addons.path}")
        val dir = File(addons, FOLDER)
        adoptCaseVariants(addons, dir, FOLDER)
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

    @Synchronized
    internal fun installPacks(
        addons: File,
        enabled: Boolean,
        packs: Map<String, Map<String, ByteArray>>,
    ) {
        if (!addons.isDirectory && !addons.mkdirs()) throw IOException("无法创建插件目录：${addons.path}")
        cleanupStalePacks(addons)
        for ((pack, files) in packs) {
            installPack(addons, pack, files, enabled)
        }
    }

    @Synchronized
    internal fun installPack(
        addons: File,
        pack: String,
        files: Map<String, ByteArray>,
        enabled: Boolean,
    ): File {
        require(files.isNotEmpty() && files.keys.all { it.isNotBlank() && '/' !in it && '\\' !in it && it != "." && it != ".." })
        if (!addons.isDirectory && !addons.mkdirs()) throw IOException("无法创建插件目录：${addons.path}")
        val dir = File(addons, pack)
        adoptCaseVariants(addons, dir, pack)
        if (dir.exists() && !dir.isDirectory && !dir.delete()) throw IOException("无法替换 ${dir.path}")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建插件目录：${dir.path}")
        val tocName = "$pack.toc"
        val targetFiles = LinkedHashMap<String, ByteArray>(files.size)
        for ((name, bytes) in files) {
            val targetName = if (!enabled && (name == tocName || name.endsWith(".toc"))) "$name.disabled" else name
            targetFiles[targetName] = bytes
        }
        dir.listFiles()?.forEach { entry ->
            if (entry.name !in targetFiles || !entry.isFile) {
                if (!entry.deleteRecursively()) throw IOException("无法删除旧文件：${entry.path}")
            }
        }
        for ((name, bytes) in targetFiles) write(File(dir, name), bytes)
        return dir
    }

    internal fun cleanupStalePacks(addons: File) {
        addons.listFiles()?.forEach { entry ->
            if (entry.name.startsWith(PACK_PREFIX, ignoreCase = true) &&
                entry.name.lowercase() !in PACK_SET_LOWER
            ) {
                if (!entry.deleteRecursively()) throw IOException("无法删除旧障碍包：${entry.path}")
            }
        }
    }

    /** Renames [toc] to `.toc.disabled` so WoW leaves the addon installed but unloaded. */
    private fun disableToc(toc: File) {
        if (!toc.isFile) return
        val dest = File(toc.parentFile, toc.name + ".disabled")
        if (dest.exists() && !dest.delete()) throw IOException("无法禁用 ${toc.path}")
        if (!toc.renameTo(dest)) throw IOException("无法禁用 ${toc.path}")
    }

    private fun adoptCaseVariants(addons: File, dir: File, folder: String) {
        val variants = addons.listFiles()
            ?.filter { it.name != folder && it.name.equals(folder, ignoreCase = true) }
            .orEmpty()
        for (variant in variants) {
            val aside = File(addons, ".$folder-${System.nanoTime()}.old")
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

