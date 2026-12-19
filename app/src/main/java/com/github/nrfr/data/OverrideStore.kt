package com.github.nrfr.data

import android.content.Context
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.PersistenceMode
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * 记录本应用对每张 SIM 卡（按 subId 与 ICCID）写入的覆盖项,用于：
 * 1. 后续只修改某一项时自动保留其他已设置的覆盖项（避免 overrideConfig 互相清空）；
 * 2. 记录上次写入的持久化模式（PERSISTENT / TEMPORARY）；
 * 3. 在切换 SIM 卡、换卡或重启时按 ICCID 精准回填/自动重放。
 */
object OverrideStore {
    internal const val PREF_NAME = "nrfr_overrides_v2"

    data class StoredOverride(
        val countryCode: String = "",
        val carrierName: String = "",
        val featureIds: Set<String> = emptySet(),
        val customEntries: List<ConfigEntry> = emptyList(),
        val persistenceMode: PersistenceMode = PersistenceMode.UNKNOWN,
        val profileId: String? = null,
        val mergeExisting: Boolean = true
    )

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun load(context: Context, subId: Int): StoredOverride {
        val raw = prefs(context).getString("sub_$subId", null) ?: return StoredOverride()
        return deserialize(raw)
    }

    internal fun serialize(override: StoredOverride): String = JSONObject().apply {
        put("countryCode", override.countryCode)
        put("carrierName", override.carrierName)
        put("featureIds", JSONArray(override.featureIds.toList()))
        put("customEntries", JSONArray().apply {
            override.customEntries.forEach { put(it.toJson()) }
        })
        put("persistenceMode", override.persistenceMode.name)
        put("profileId", override.profileId ?: "")
        put("mergeExisting", override.mergeExisting)
    }.toString()

    internal fun deserialize(raw: String): StoredOverride = runCatching {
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
            persistenceMode = mode,
            profileId = obj.optString("profileId", "").ifBlank { null },
            mergeExisting = if (obj.has("mergeExisting")) obj.optBoolean("mergeExisting", true) else true
        )
    }.getOrDefault(StoredOverride())

    private fun iccidDigest(iccid: String): String {
        val normalized = iccid.trim().uppercase()
        return MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(24)
    }

    /**
     * 换卡、重启或双卡槽位调整后 subId / slot 都可能变化，因此非空 ICCID 仅按 ICCID
     * 的哈希匹配；只有拿不到 ICCID 时才退回槽位键。
     */
    internal fun cardKey(iccid: String, slot: Int): String {
        if (iccid.trim().isEmpty()) return "slot_$slot"
        return "iccid_${iccidDigest(iccid)}"
    }

    /** 1.2.x 及更早版本使用过的 slot+ICCID 键，仅用于读取迁移与清理。 */
    internal fun legacyCardKey(iccid: String, slot: Int): String {
        if (iccid.trim().isEmpty()) return "slot_$slot"
        return "iccid_${slot}_${iccidDigest(iccid)}"
    }

    internal fun bindingKey(iccid: String, slot: Int): String =
        if (iccid.isBlank()) "binding_slot_$slot" else "binding_${cardKey(iccid, slot)}"

    internal fun legacyBindingKey(iccid: String, slot: Int): String? =
        if (iccid.isBlank()) null else "binding_${legacyCardKey(iccid, slot)}"

    fun loadForCard(context: Context, subId: Int, iccid: String, slot: Int): StoredOverride {
        val p = prefs(context)
        val keys = buildList {
            add("card_${cardKey(iccid, slot)}")
            if (iccid.isNotBlank()) add("card_${legacyCardKey(iccid, slot)}")
            add("sub_$subId")
        }
        for (key in keys) {
            val raw = p.getString(key, null) ?: continue
            runCatching { deserialize(raw) }.getOrNull()?.let { return it }
        }
        return StoredOverride()
    }

    fun save(context: Context, subId: Int, override: StoredOverride) {
        prefs(context).edit().putString("sub_$subId", serialize(override)).apply()
    }

    fun saveForCard(
        context: Context,
        subId: Int,
        iccid: String,
        slot: Int,
        override: StoredOverride
    ) {
        prefs(context).edit()
            .putString("sub_$subId", serialize(override))
            .putString("card_${cardKey(iccid, slot)}", serialize(override))
            .apply {
                if (iccid.isNotBlank()) {
                    putString("card_${legacyCardKey(iccid, slot)}", serialize(override))
                }
            }
            .apply()
    }

    fun clear(context: Context, subId: Int) {
        prefs(context).edit().remove("sub_$subId").apply()
    }

    fun clearForCard(context: Context, subId: Int, iccid: String, slot: Int) {
        prefs(context).edit()
            .remove("sub_$subId")
            .remove("card_${cardKey(iccid, slot)}")
            .apply {
                if (iccid.isNotBlank()) remove("card_${legacyCardKey(iccid, slot)}")
            }
            .apply()
    }

    fun saveBinding(context: Context, iccid: String, slot: Int, profileId: String) {
        prefs(context).edit().putString(bindingKey(iccid, slot), profileId).apply()
    }

    fun saveBinding(context: Context, subId: Int, profileId: String) {
        prefs(context).edit().putString("binding_sub_$subId", profileId).apply()
    }

    fun getBoundProfileId(context: Context, iccid: String, slot: Int): String? {
        val p = prefs(context)
        val keys = buildList {
            if (iccid.isNotBlank()) {
                add("binding_${cardKey(iccid, slot)}")
                add("binding_${legacyCardKey(iccid, slot)}")
            }
            add("binding_slot_$slot")
        }
        for (key in keys) {
            p.getString(key, null)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    fun getBoundProfileId(context: Context, subId: Int, iccid: String, slot: Int): String? {
        val p = prefs(context)
        val keys = buildList {
            if (iccid.isNotBlank()) {
                add("binding_${cardKey(iccid, slot)}")
                add("binding_${legacyCardKey(iccid, slot)}")
            }
            add("binding_slot_$slot")
            add("binding_sub_$subId")
        }
        for (key in keys) {
            p.getString(key, null)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    fun clearBindingsForProfile(context: Context, profileId: String) {
        val p = prefs(context)
        val editor = p.edit()
        for ((key, value) in p.all) {
            if (key.startsWith("binding_") && value == profileId) {
                editor.remove(key)
            }
        }
        editor.apply()
    }

    fun clearBindingForCard(context: Context, subId: Int, iccid: String, slot: Int) {
        val editor = prefs(context).edit()
            .remove("binding_sub_$subId")
            .remove("binding_slot_$slot")
        if (iccid.isNotBlank()) {
            editor.remove("binding_${cardKey(iccid, slot)}")
            editor.remove("binding_${legacyCardKey(iccid, slot)}")
        }
        editor.apply()
    }
}
