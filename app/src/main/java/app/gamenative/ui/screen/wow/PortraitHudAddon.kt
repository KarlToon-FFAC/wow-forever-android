package app.gamenative.ui.screen.wow

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.io.IOException

/** Only the launcher-owned addon is updated. A normal canvas disables it before the next login. */
internal fun prepareHudAddon(context: Context, addons: File, enabled: Boolean) {
    val dir = File(addons, "WFP_PortraitHUD")
    if (!enabled && !dir.exists()) return
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建分屏 HUD 插件目录")
    fun write(name: String, bytes: ByteArray) {
        val file = AtomicFile(File(dir, name))
        if (try { file.readFully().contentEquals(bytes) } catch (_: java.io.FileNotFoundException) { false }) return
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }
    if (enabled) {
        for (name in listOf("HUD.lua", "WFP_PortraitHUD.toc")) {
            write(name, context.assets.open("portrait-hud/$name").use { it.readBytes() })
        }
    }
    write("Mode.lua", ("local _, state = ...\nstate.enabled = $enabled\n").toByteArray())
}
