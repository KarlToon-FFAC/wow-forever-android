package app.gamenative.actionbar

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.winlator.inputcontrols.InputControlsManager
import com.winlator.inputcontrols.RadialMenu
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
            write(dir, name, app.gamenative.ui.screen.wow.AddonAssetCache.bytes(context, "actionbar/$name"))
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
    /**
     * Enemy numbers used by radial slots, each with the flick direction (degrees clockwise from up)
     * of the first wheel or quick-direction slot that holds it. Grid cells have no direction, and a
     * menu bound to nearby non-friendly units uses every number without a fixed direction.
     */
    internal fun collectEnemies(profile: JSONObject, into: MutableMap<Int, Int?> = sortedMapOf()): MutableMap<Int, Int?> {
        val elements = profile.optJSONArray("elements")
        if (elements != null) {
            for (i in 0 until elements.length()) {
                if (elements.optJSONObject(i)?.optString("type") == "ENEMY_MONITOR") {
                    for (k in 1..RadialMenu.MAX_ENEMY_INDEX) if (!into.containsKey(k)) into[k] = null
                    break
                }
            }
        }
        val menus = profile.optJSONArray("radialMenus") ?: return into
        for (i in 0 until menus.length()) {
            val menu = RadialMenu.fromJSONObject(menus.optJSONObject(i) ?: continue)
            if (menu.isNearbyEnemies) {
                for (k in 1..RadialMenu.MAX_ENEMY_INDEX) if (!into.containsKey(k)) into[k] = null
                continue
            }
            val selection = menu.selectionSlots
            selection.forEachIndexed { index, slot ->
                if (slot.enemyIndex == 0) return@forEachIndexed
                val direction = if (app.gamenative.ui.screen.xserver.GridMenuLayout.usesGrid(menu.style, selection.size)) null
                    else Math.round(index * 360f / selection.size) % 360
                if (into[slot.enemyIndex] == null) into[slot.enemyIndex] = direction
            }
        }
        return into
    }
    /** True when a radial menu with enemy cells or a persistent enemy monitor shows threat on them (see [RadialMenu.usesThreat]). */
    internal fun collectThreat(profile: JSONObject): Boolean {
        val elements = profile.optJSONArray("elements")
        if (elements != null) {
            for (i in 0 until elements.length()) {
                if (elements.optJSONObject(i)?.optString("type") == "ENEMY_MONITOR") return true
            }
        }
        val menus = profile.optJSONArray("radialMenus") ?: return false
        for (i in 0 until menus.length()) {
            if (RadialMenu.fromJSONObject(menus.optJSONObject(i) ?: continue).usesThreat()) return true
        }
        return false
    }
    /** True when a radial menu is bound to WoW raid-target markers on the current target. */
    internal fun collectRaidMarks(profile: JSONObject): Boolean {
        val menus = profile.optJSONArray("radialMenus") ?: return false
        for (i in 0 until menus.length()) {
            val menu = menus.optJSONObject(i) ?: continue
            if (menu.optBoolean("raidMarkers") && !menu.optBoolean("nearbyEnemies")) return true
            val items = menu.optJSONArray("slots") ?: continue
            for (k in 0 until items.length()) {
                if (items.optJSONObject(k)?.optInt("raidMark", 0) in 1..RadialMenu.MAX_RAID_MARK) return true
            }
        }
        return false
    }
    /** True when a radial slot, whole-party menu, or a persistent party monitor element uses party data. */
    internal fun collectParty(profile: JSONObject): Boolean {
        val elements = profile.optJSONArray("elements")
        if (elements != null) {
            for (i in 0 until elements.length()) {
                if (elements.optJSONObject(i)?.optString("type") == "PARTY_MONITOR") return true
            }
        }
        val menus = profile.optJSONArray("radialMenus") ?: return false
        for (i in 0 until menus.length()) {
            val menu = menus.optJSONObject(i) ?: continue
            if (menu.optBoolean("nearbyParty") && !menu.optBoolean("nearbyEnemies")) return true
            val items = menu.optJSONArray("slots") ?: continue
            for (k in 0 until items.length()) {
                if (items.optJSONObject(k)?.optInt("partyIndex", 0) in 1..RadialMenu.MAX_PARTY_INDEX) return true
            }
        }
        return false
    }
    /**
     * True when any button, radial slot or controller binding of [profileText] (a saved .icp) uses the
     * "点击当前目标姓名板" action. Bindings are stored by enum name wherever they appear.
     */
    internal fun usesTargetNameplateClick(profileText: String): Boolean =
        profileText.contains(com.winlator.inputcontrols.Binding.CLICK_TARGET_NAMEPLATE_LEFT.name) ||
            profileText.contains(com.winlator.inputcontrols.Binding.CLICK_TARGET_NAMEPLATE_RIGHT.name)

    /**
     * [targetPlate] asks the addon for the current target's plate marker. Without enemy numbers it only
     * marks plates (the numbered badges stay hidden), so clicking the target works on its own.
     */
    internal fun slotsLua(slots: Collection<Int>, enemies: Map<Int, Int?>, targetPlate: Boolean = false, party: Boolean = false,
                          threat: Boolean = false, raidMarks: Boolean = false): String = buildString {
        append("local _, ns = ...\nns.slots = {${slots.joinToString(",")}}\n")
        // Threat captions name party holders, so the roster is relayed with it.
        val withThreat = threat && enemies.isNotEmpty()
        if (party || withThreat) append("ns.party = true\n")
        if (raidMarks) append("ns.raidMarks = true\n")
        val target = (if (targetPlate) ", target=true" else "") + (if (withThreat) ", threat=true" else "")
        val count = enemies.keys.maxOrNull()
        if (count == null) {
            if (targetPlate) append("ns.enemy = {count=0$target, dirs={}}\n")
            return@buildString
        }
        val dirs = enemies.entries.filter { it.value != null }.joinToString(",") { "[${it.key}]=${it.value}" }
        append("ns.enemy = {count=$count$target, dirs={$dirs}}\n")
    }
    // Skip re-scanning .icp profiles when their mtime/size stamp matches the last update this process.
    @Volatile private var profilesStamp: String? = null
    @Volatile private var cachedHasSlots = false
    @Volatile private var cachedEnemy = false
    @Volatile private var cachedParty = false

    private fun update(context: Context, dir: File) {
        val profilesDir = InputControlsManager.getProfilesDir(context)
        val stamp = profileStamp(profilesDir)
        if (stamp != null && stamp == profilesStamp && File(dir, "Slots.lua").isFile) {
            ActionBarSync.hasActionSlots = cachedHasSlots
            EnemySync.enabled = cachedEnemy
            PartySync.enabled = cachedParty
            ActionBarSync.enabled = true
            return
        }
        val slots = sortedSetOf<Int>()
        val enemies = sortedMapOf<Int, Int?>()
        var targetPlate = false
        var party = false
        var threat = false
        var raidMarks = false
        profilesDir.listFiles { f -> f.name.endsWith(".icp") }?.forEach { f ->
            runCatching {
                val text = AtomicFile(f).openRead().bufferedReader().use { it.readText() }
                val profile = JSONObject(text)
                slots.addAll(collect(profile))
                collectEnemies(profile, enemies)
                if (usesTargetNameplateClick(text)) targetPlate = true
                if (collectParty(profile)) party = true
                if (collectThreat(profile)) threat = true
                if (collectRaidMarks(profile)) raidMarks = true
            }.onFailure { Log.w("ActionBars", "Cannot read ${f.name}", it) }
        }
        ActionBarSync.hasActionSlots = slots.isNotEmpty()
        EnemySync.enabled = enemies.isNotEmpty() || targetPlate
        PartySync.enabled = party || (threat && enemies.isNotEmpty())
        ActionBarSync.enabled = true
        write(dir, "Slots.lua", slotsLua(slots, enemies, targetPlate, party, threat, raidMarks).toByteArray())
        profilesStamp = stamp
        cachedHasSlots = ActionBarSync.hasActionSlots
        cachedEnemy = EnemySync.enabled
        cachedParty = PartySync.enabled
    }

    private fun profileStamp(profilesDir: File): String? {
        if (!profilesDir.isDirectory) return ""
        val files = profilesDir.listFiles { f -> f.name.endsWith(".icp") } ?: return ""
        return buildString {
            files.sortedBy { it.name }.forEach { f ->
                append(f.name).append(':').append(f.length()).append(':').append(f.lastModified()).append('|')
            }
        }
    }
    private fun write(dir: File, name: String, bytes: ByteArray) {
        val f = AtomicFile(File(dir, name))
        if (runCatching { f.readFully().contentEquals(bytes) }.getOrDefault(false)) return
        val output = f.startWrite()
        try { output.write(bytes); f.finishWrite(output) } catch (e: IOException) { f.failWrite(output); throw e }
    }
}
