package com.github.nrfr.data

import android.content.Context
import com.github.nrfr.model.CarrierProfile
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 管理用户自定义配置方案（Profile）以及下拉快捷磁贴的默认方案。
 */
object ProfileStore {
    private const val PREF_NAME = "nrfr_profiles_v1"
    private const val KEY_PROFILES = "profiles_json"
    private const val KEY_TILE_PROFILE_ID = "tile_profile_id"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun loadAll(context: Context): List<CarrierProfile> {
        val raw = prefs(context).getString(KEY_PROFILES, null) ?: return emptyList()
        return parseProfiles(raw)
    }

    fun saveAll(context: Context, profiles: List<CarrierProfile>) {
        prefs(context).edit().putString(KEY_PROFILES, encodeProfiles(profiles)).apply()
    }

    internal fun encodeProfiles(profiles: List<CarrierProfile>): String =
        JSONArray().apply { profiles.forEach { put(it.toJson()) } }.toString()

    internal fun parseProfiles(raw: String): List<CarrierProfile> = runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { CarrierProfile.fromJson(it) }?.let { add(it) }
            }
        }
    }.getOrDefault(emptyList())

    fun upsert(context: Context, profile: CarrierProfile): List<CarrierProfile> {
        val list = loadAll(context).toMutableList()
        val index = list.indexOfFirst { it.id == profile.id }
        if (index >= 0) {
            list[index] = profile
        } else {
            list.add(0, profile)
        }
        saveAll(context, list)
        return list
    }

    fun delete(context: Context, id: String): List<CarrierProfile> {
        val list = loadAll(context).filterNot { it.id == id }
        saveAll(context, list)
        if (getTileProfileId(context) == id) {
            setTileProfileId(context, null)
        }
        OverrideStore.clearBindingsForProfile(context, id)
        return list
    }

    fun getTileProfileId(context: Context): String? =
        prefs(context).getString(KEY_TILE_PROFILE_ID, null)

    fun setTileProfileId(context: Context, id: String?) {
        prefs(context).edit().putString(KEY_TILE_PROFILE_ID, id).apply()
    }

    fun exportToJson(profiles: List<CarrierProfile>): String {
        val root = JSONObject().apply {
            put("version", 1)
            put("profiles", JSONArray().apply {
                profiles.forEach { put(it.toJson()) }
            })
        }
        return root.toString(2)
    }

    internal fun generateProfileId(): String = "profile_${UUID.randomUUID()}"

    internal fun parseImportedProfiles(jsonText: String): List<CarrierProfile> {
        val trimmed = jsonText.trim()
        val parsed = mutableListOf<CarrierProfile>()
        val seenIds = mutableSetOf<String>()
        fun addProfile(profile: CarrierProfile?) {
            profile ?: return
            val uniqueId = if (profile.id.isBlank() || !seenIds.add(profile.id)) {
                generateProfileId().also { seenIds.add(it) }
            } else {
                profile.id
            }
            parsed.add(if (uniqueId == profile.id) profile else profile.copy(id = uniqueId))
        }
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                addProfile(arr.optJSONObject(i)?.let { CarrierProfile.fromJson(it) })
            }
        } else {
            val root = JSONObject(trimmed)
            val arr = root.optJSONArray("profiles")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    addProfile(arr.optJSONObject(i)?.let { CarrierProfile.fromJson(it) })
                }
            } else {
                addProfile(CarrierProfile.fromJson(root))
            }
        }

        if (parsed.isEmpty()) {
            throw IllegalArgumentException("JSON 中未找到有效配置方案")
        }
        return parsed
    }

    internal fun mergeProfiles(
        existing: List<CarrierProfile>,
        incoming: List<CarrierProfile>
    ): Pair<Int, List<CarrierProfile>> {
        val merged = existing.toMutableList()
        var addedCount = 0
        for (item in incoming) {
            val idx = merged.indexOfFirst { it.id == item.id }
            if (idx >= 0) {
                merged[idx] = item
            } else {
                merged.add(0, item)
                addedCount++
            }
        }
        return (if (addedCount > 0) addedCount else incoming.size) to merged
    }

    fun importFromJson(context: Context, jsonText: String): Pair<Int, List<CarrierProfile>> {
        val parsed = parseImportedProfiles(jsonText)
        val (count, merged) = mergeProfiles(loadAll(context), parsed)
        saveAll(context, merged)
        return count to merged
    }
}
