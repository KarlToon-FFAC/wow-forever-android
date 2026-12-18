package app.gamenative.chat

import android.content.Context
import java.io.File
import java.io.IOException

/**
 * Bundled addon that listens to recent WoW whisper partners and paints [ChatWhisperWire] so
 * the chat-channel radial menu can dynamically populate "回复 <玩家名>" options.
 *
 * Completely independent from ActionBarAddon / ActionBars.lua. Enabled by default.
 */
object ChatChannelAddon {
    const val FOLDER = "WFP_ChatChannels"
    internal const val ASSET_DIR = "bundled-addons/$FOLDER"
    internal val FILES = listOf("WFP_ChatChannels.toc", "ChatChannels.lua", "README.txt")

    @Synchronized fun install(context: Context, addons: File): File =
        install(addons, app.gamenative.ui.screen.wow.AddonAssetCache.map(context, ASSET_DIR, FILES))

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
        // Re-enable if a previous session left it disabled.
        val disabled = File(dir, "WFP_ChatChannels.toc.disabled")
        val toc = File(dir, "WFP_ChatChannels.toc")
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
