package com.dangvpn.app.data

import android.content.Context
import com.dangvpn.app.model.AppSettings
import com.dangvpn.app.model.ServerGroup
import com.dangvpn.app.model.ServerProfile
import org.json.JSONArray
import org.json.JSONObject

class ProfileStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("dangvpn_store", Context.MODE_PRIVATE)

    init {
        // One-time cleanup: remove legacy empty default carrier groups if upgrading from v2.0.0
        if (!prefs.getBoolean(KEY_CLEANED_EMPTY_DEFAULTS, false)) {
            val allProfiles = getProfiles()
            val cleaned = getGroups().filterNot { g ->
                (g.id == "grp_viettel" || g.id == "grp_vina") && allProfiles.none { it.groupId == g.id }
            }
            saveGroups(cleaned)
            val active = getActiveGroupId()
            if (active != ServerGroup.ID_ALL && cleaned.none { it.id == active }) {
                saveActiveGroupId(ServerGroup.ID_ALL)
            }
            prefs.edit().putBoolean(KEY_CLEANED_EMPTY_DEFAULTS, true).apply()
        }
    }

    fun getGroups(): MutableList<ServerGroup> {
        val raw = prefs.getString(KEY_GROUPS, "[]") ?: "[]"
        val list = mutableListOf<ServerGroup>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list += ServerGroup.fromJson(arr.getJSONObject(i))
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun saveGroups(list: List<ServerGroup>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_GROUPS, arr.toString()).apply()
    }

    fun createGroup(name: String, subUrl: String = ""): ServerGroup {
        val cleanName = name.trim().ifBlank { "Mục mới" }
        val groups = getGroups()
        val existing = groups.firstOrNull { it.name.equals(cleanName, ignoreCase = true) && subUrl.isBlank() }
        if (existing != null) return existing
        val created = ServerGroup(name = cleanName, subUrl = subUrl.trim())
        groups += created
        saveGroups(groups)
        return created
    }

    fun renameGroup(groupId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        val groups = getGroups().map { if (it.id == groupId) it.copy(name = clean) else it }
        saveGroups(groups)
    }

    fun updateGroupTimestamp(groupId: String, ts: Long) {
        val groups = getGroups().map { if (it.id == groupId) it.copy(lastUpdated = ts) else it }
        saveGroups(groups)
    }

    fun deleteGroup(groupId: String) {
        val groups = getGroups().filterNot { it.id == groupId }
        saveGroups(groups)
        val remaining = getProfiles().filterNot { it.groupId == groupId }
        saveProfiles(remaining)
        if (getActiveGroupId() == groupId) {
            saveActiveGroupId(ServerGroup.ID_ALL)
        }
        if (remaining.none { it.id == getSelectedId() }) {
            remaining.firstOrNull()?.let { saveSelectedId(it.id) }
        }
    }

    fun getActiveGroupId(): String = prefs.getString(KEY_ACTIVE_GROUP, ServerGroup.ID_ALL) ?: ServerGroup.ID_ALL

    fun saveActiveGroupId(groupId: String) {
        prefs.edit().putString(KEY_ACTIVE_GROUP, groupId).apply()
    }

    fun getProfiles(): MutableList<ServerProfile> {
        val raw = prefs.getString(KEY_PROFILES, "[]") ?: "[]"
        val list = mutableListOf<ServerProfile>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list += ServerProfile.fromJson(arr.getJSONObject(i))
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun getProfilesInGroup(groupId: String): MutableList<ServerProfile> {
        val all = getProfiles()
        return if (groupId == ServerGroup.ID_ALL) all else all.filter { it.groupId == groupId }.toMutableList()
    }

    fun saveProfiles(list: List<ServerProfile>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_PROFILES, arr.toString()).apply()
    }

    fun getSelectedId(): String? = prefs.getString(KEY_SELECTED_ID, null)

    fun saveSelectedId(id: String) {
        prefs.edit().putString(KEY_SELECTED_ID, id).apply()
    }

    fun getSelectedProfile(): ServerProfile? {
        val list = getProfiles()
        val id = getSelectedId()
        return list.firstOrNull { it.id == id } ?: list.firstOrNull()
    }

    fun addProfiles(newOnes: List<ServerProfile>, targetGroupId: String): Int {
        val normalizedGroupId = if (targetGroupId == ServerGroup.ID_ALL) ServerGroup.ID_UNGROUPED else targetGroupId
        val existing = getProfiles()
        var added = 0
        for (raw in newOnes) {
            val p = raw.copy(groupId = normalizedGroupId)
            val dup = existing.any {
                it.groupId == p.groupId &&
                    it.protocol == p.protocol &&
                    it.address == p.address &&
                    it.port == p.port &&
                    it.uuid == p.uuid &&
                    it.sni == p.sni &&
                    it.path == p.path &&
                    it.fingerprint == p.fingerprint &&
                    it.spoof == p.spoof
            }
            if (!dup) {
                existing += p
                added++
            }
        }
        saveProfiles(existing)
        if (getSelectedId() == null && existing.isNotEmpty()) {
            saveSelectedId(existing.first().id)
        }
        return added
    }

    fun replaceGroupProfiles(groupId: String, nodes: List<ServerProfile>) {
        val kept = getProfiles().filterNot { it.groupId == groupId }.toMutableList()
        kept.addAll(nodes.map { it.copy(groupId = groupId) })
        saveProfiles(kept)
    }

    fun batchReplaceAddress(groupId: String, newAddress: String): Int {
        val clean = newAddress.trim()
        if (clean.isEmpty()) return 0
        var count = 0
        val updated = getProfiles().map { p ->
            if (groupId == ServerGroup.ID_ALL || p.groupId == groupId) {
                count++
                p.copy(address = clean)
            } else p
        }
        saveProfiles(updated)
        return count
    }

    fun removeDuplicates(groupId: String): Int {
        val seen = HashSet<String>()
        var removed = 0
        val kept = mutableListOf<ServerProfile>()
        for (p in getProfiles()) {
            if (groupId == ServerGroup.ID_ALL || p.groupId == groupId) {
                val key = "${p.groupId}|${p.protocol}|${p.address}|${p.port}|${p.uuid}|${p.sni}|${p.path}|${p.fingerprint}|${p.spoof}"
                if (!seen.add(key)) {
                    removed++
                    continue
                }
            }
            kept += p
        }
        saveProfiles(kept)
        return removed
    }

    fun updateProfile(updated: ServerProfile) {
        val list = getProfiles()
        val idx = list.indexOfFirst { it.id == updated.id }
        if (idx >= 0) {
            list[idx] = updated
            saveProfiles(list)
        }
    }

    fun deleteProfile(id: String) {
        val list = getProfiles().filterNot { it.id == id }
        saveProfiles(list)
        if (getSelectedId() == id) {
            list.firstOrNull()?.let { saveSelectedId(it.id) }
        }
    }

    fun getSettings(): AppSettings {
        val raw = prefs.getString(KEY_SETTINGS, null) ?: return AppSettings()
        return try {
            AppSettings.fromJson(JSONObject(raw))
        } catch (_: Exception) {
            AppSettings()
        }
    }

    fun saveSettings(s: AppSettings) {
        prefs.edit().putString(KEY_SETTINGS, s.toJson().toString()).apply()
    }

    companion object {
        private const val KEY_CLEANED_EMPTY_DEFAULTS = "cleaned_empty_defaults_v201"
        private const val KEY_GROUPS = "groups_json"
        private const val KEY_ACTIVE_GROUP = "active_group_id"
        private const val KEY_PROFILES = "profiles_json"
        private const val KEY_SELECTED_ID = "selected_id"
        private const val KEY_SETTINGS = "settings_json"
    }
}
