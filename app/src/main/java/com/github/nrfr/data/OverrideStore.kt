package com.github.nrfr.data

import android.content.Context
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.PersistenceMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * 记录本应用对每张 SIM 卡（按 subId）写入的覆盖项,用于：
 * 1. 后续只修改某一项时自动保留其他已设置的覆盖项（避免 overrideConfig 互相清空）；
 * 2. 记录上次写入的持久化模式（PERSISTENT / TEMPORARY）；
 * 3. 在切换 SIM 卡时精准回填进阶开关与专家模式自定义键值对。
 */
object OverrideStore {
    private const val PREF_NAME = "nrfr_overrides_v2"

    data class StoredOverride(
        val countryCode: String = "",
        val carrierName: String = "",
        val featureIds: Set<String> = emptySet(),
        val customEntries: List<ConfigEntry> = emptyList(),
        val persistenceMode: PersistenceMode = PersistenceMode.UNKNOWN
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context, subId: Int): StoredOverride {
        val raw = prefs(context).getString("sub_$subId", null) ?: return StoredOverride()
        return runCatching {
            val obj = JSONObject(raw)
            val features = mutableSetOf<String>()
            obj.optJSONArray("featureIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optString(i).takeIf { it.isNotBlank() }?.let { features.add(it) }
                }
            }
            val custom = mutableListOf<ConfigEntry>()
            obj.optJSONArray("customEntries")?.let { arr ->
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { ConfigEntry.fromJson(it) }?.let { custom.add(it) }
                }
            }
            val mode = runCatching {
                PersistenceMode.valueOf(obj.optString("persistenceMode", PersistenceMode.UNKNOWN.name))
            }.getOrDefault(PersistenceMode.UNKNOWN)
            StoredOverride(
                countryCode = obj.optString("countryCode", ""),
                carrierName = obj.optString("carrierName", ""),
                featureIds = features,
                customEntries = custom,
                persistenceMode = mode
            )
        }.getOrDefault(StoredOverride())
    }

    fun save(context: Context, subId: Int, override: StoredOverride) {
        val obj = JSONObject().apply {
            put("countryCode", override.countryCode)
            put("carrierName", override.carrierName)
            put("featureIds", JSONArray(override.featureIds.toList()))
            put("customEntries", JSONArray().apply {
                override.customEntries.forEach { put(it.toJson()) }
            })
            put("persistenceMode", override.persistenceMode.name)
        }
        prefs(context).edit().putString("sub_$subId", obj.toString()).apply()
    }

    fun clear(context: Context, subId: Int) {
        prefs(context).edit().remove("sub_$subId").apply()
    }
}
