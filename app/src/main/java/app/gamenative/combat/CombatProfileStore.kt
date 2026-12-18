package app.gamenative.combat

import android.content.Context
import app.gamenative.actionbar.WowCharacter
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent store for [CombatProfile]s and per-character auto-bindings (following
 * [app.gamenative.ui.screen.xserver.CharacterLayoutBindings] conventions: playerId primary key,
 * normalized name@realm fallback).
 *
 * Uses a lightweight [KeyValueStorage] abstraction so all binding and CRUD logic can be unit-tested
 * on the JVM without Robolectric or Android SharedPreferences.
 */
class CombatProfileStore(private val storage: KeyValueStorage) {

    interface KeyValueStorage {
        fun getString(key: String): String?
        fun putString(key: String, value: String?)
    }

    private class PrefsStorage(context: Context) : KeyValueStorage {
        private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        override fun getString(key: String): String? = prefs.getString(key, null)
        override fun putString(key: String, value: String?) {
            val ed = prefs.edit()
            if (value == null) ed.remove(key) else ed.putString(key, value)
            ed.apply()
        }
    }

    constructor(context: Context) : this(PrefsStorage(context))

    fun listProfiles(): List<CombatProfile> {
        val raw = storage.getString(KEY_PROFILES)
        if (raw.isNullOrBlank()) {
            val defaults = CombatProfileTemplates.allTemplates()
            saveProfiles(defaults)
            return defaults
        }
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return CombatProfileTemplates.allTemplates()
        val out = ArrayList<CombatProfile>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val parsed = CombatProfileJson.fromJson(obj)
            if (parsed is CombatProfileJson.ParseResult.Success) out.add(parsed.profile)
        }
        return if (out.isEmpty()) CombatProfileTemplates.allTemplates() else out
    }

    fun getProfile(id: String): CombatProfile? = listProfiles().firstOrNull { it.id == id }

    fun saveProfile(profile: CombatProfile) {
        val current = listProfiles().toMutableList()
        val idx = current.indexOfFirst { it.id == profile.id }
        if (idx >= 0) current[idx] = profile else current.add(profile)
        saveProfiles(current)
    }

    fun deleteProfile(id: String) {
        val remaining = listProfiles().filterNot { it.id == id }
        saveProfiles(if (remaining.isEmpty()) listOf(CombatProfileTemplates.generalStarter()) else remaining)
        if (activeProfileId() == id) setActiveProfileId(null)
        // Clean up character bindings pointing at the deleted profile.
        val bindings = loadBindings()
        val toRemove = bindings.keys().asSequence().filter { bindings.optString(it) == id }.toList()
        if (toRemove.isNotEmpty()) {
            toRemove.forEach { bindings.remove(it) }
            storage.putString(KEY_CHAR_BINDINGS, bindings.toString())
        }
    }

    fun activeProfileId(): String? = storage.getString(KEY_ACTIVE_PROFILE_ID)

    fun setActiveProfileId(id: String?) {
        storage.putString(KEY_ACTIVE_PROFILE_ID, id)
    }

    fun activeProfile(): CombatProfile {
        val profiles = listProfiles()
        val id = activeProfileId()
        return profiles.firstOrNull { it.id == id } ?: profiles.first()
    }

    /** Binds [character] to [profileId] (both playerId and name@realm keys, matching CharacterLayoutBindings). */
    internal fun bindCharacter(character: WowCharacter, profileId: String) {
        val bindings = loadBindings()
        for (key in keysFor(character)) bindings.put(key, profileId)
        storage.putString(KEY_CHAR_BINDINGS, bindings.toString())
    }

    internal fun unbindCharacter(character: WowCharacter) {
        val bindings = loadBindings()
        for (key in keysFor(character)) bindings.remove(key)
        storage.putString(KEY_CHAR_BINDINGS, bindings.toString())
    }

    /** Resolves the bound profile id for [character] (playerId first, then name@realm fallback). */
    internal fun boundProfileId(character: WowCharacter?): String? {
        if (character == null) return null
        val bindings = loadBindings()
        for (key in keysFor(character)) {
            val id = bindings.optString(key, "")
            if (id.isNotEmpty()) return id
        }
        return null
    }

    /** Returns the bound [CombatProfile] for [character], or falls back to [activeProfile]. */
    internal fun resolveForCharacter(character: WowCharacter?): CombatProfile {
        val boundId = boundProfileId(character)
        if (boundId != null) {
            getProfile(boundId)?.let { return it }
        }
        return activeProfile()
    }

    private fun saveProfiles(profiles: List<CombatProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(CombatProfileJson.toJson(it)) }
        storage.putString(KEY_PROFILES, arr.toString())
    }

    private fun loadBindings(): JSONObject {
        val raw = storage.getString(KEY_CHAR_BINDINGS) ?: return JSONObject()
        return runCatching { JSONObject(raw) }.getOrElse { JSONObject() }
    }

    companion object {
        private const val PREFS_NAME = "wow_combat_assist"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_CHAR_BINDINGS = "character_bindings_json"

        internal fun keysFor(character: WowCharacter): List<String> = buildList {
            val pid = character.playerId.trim()
            if (pid.isNotEmpty()) add("id:$pid")
            val name = character.name.trim().lowercase()
            val realm = character.realm.trim().lowercase()
            if (name.isNotEmpty()) add("nr:$name@$realm")
        }
    }
}
