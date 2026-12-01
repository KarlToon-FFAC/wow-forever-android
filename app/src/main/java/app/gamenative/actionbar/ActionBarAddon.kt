package app.gamenative.actionbar

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.winlator.inputcontrols.InputControlsManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

object ActionBarAddon {
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var directory: File? = null

    @Synchronized fun install(context: Context, addons: File) {
        val dir = File(addons, "WFP_ActionBars")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建动作条插件目录")
        for (name in listOf("ActionBars.lua", "WFP_ActionBars.toc")) {
            write(dir, name, context.assets.open("actionbar/$name").use { it.readBytes() })
        }
        directory = dir
        update(context, dir)
        ActionBarSync.reset()
    }
    @JvmStatic fun layoutSaved(context: Context) {
        val dir = directory ?: return
        val app = context.applicationContext ?: return
        writer.execute { synchronized(this) {
            if (directory == dir) runCatching { update(app, dir) }.onFailure { Log.e("ActionBars", "Cannot update Slots.lua", it) }
        } }
    }
    internal fun collect(profile: JSONObject): Set<Int> = buildSet {
        fun addSlots(items: JSONArray?, buttonsOnly: Boolean) {
            for (i in 0 until (items?.length() ?: 0)) {
                val item = items?.optJSONObject(i) ?: continue
                if (buttonsOnly && item.optString("type") != "BUTTON") continue
                val id = ActionBarSlot.valid(item.optInt("actionBarSlot")); if (id != 0) add(id)
            }
        }
        addSlots(profile.optJSONArray("elements"), true)
        val menus = profile.optJSONArray("radialMenus") ?: return@buildSet
        for (i in 0 until menus.length()) addSlots(menus.optJSONObject(i)?.optJSONArray("slots"), false)
    }
    private fun update(context: Context, dir: File) {
        val slots = sortedSetOf<Int>()
        InputControlsManager.getProfilesDir(context).listFiles { f -> f.name.endsWith(".icp") }?.forEach { f ->
            runCatching { collect(JSONObject(AtomicFile(f).openRead().bufferedReader().use { it.readText() })) }
                .onSuccess { slots.addAll(it) }.onFailure { Log.w("ActionBars", "Cannot read ${f.name}", it) }
        }
        ActionBarSync.hasActionSlots = slots.isNotEmpty()
        ActionBarSync.enabled = true
        write(dir, "Slots.lua", "local _, ns = ...\nns.slots = {${slots.joinToString(",")}}\n".toByteArray())
    }
    private fun write(dir: File, name: String, bytes: ByteArray) {
        val f = AtomicFile(File(dir, name))
        if (runCatching { f.readFully().contentEquals(bytes) }.getOrDefault(false)) return
        val output = f.startWrite()
        try { output.write(bytes); f.finishWrite(output) } catch (e: IOException) { f.failWrite(output); throw e }
    }
}
