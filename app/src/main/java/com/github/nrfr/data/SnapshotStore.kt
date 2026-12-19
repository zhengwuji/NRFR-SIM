package com.github.nrfr.data

import android.content.Context
import com.github.nrfr.model.ConfigEntry
import org.json.JSONArray
import org.json.JSONObject

/**
 * 保存/导出每张 SIM 卡的 CarrierConfig 原始快照，用于专家模式差异对比与回滚。
 */
object SnapshotStore {
    private const val PREF_NAME = "nrfr_carrier_snapshots_v1"
    private const val KEY_PREFIX = "snapshot_sub_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun save(context: Context, subId: Int, entries: List<ConfigEntry>) {
        val json = JSONObject().apply {
            put("version", 1)
            put("createdAt", System.currentTimeMillis())
            put("entries", entriesToJson(entries))
        }
        prefs(context).edit().putString(KEY_PREFIX + subId, json.toString()).apply()
    }

    fun load(context: Context, subId: Int): List<ConfigEntry>? {
        val raw = prefs(context).getString(KEY_PREFIX + subId, null) ?: return null
        return runCatching { parseSnapshot(raw) }.getOrNull()
    }

    fun clear(context: Context, subId: Int) {
        prefs(context).edit().remove(KEY_PREFIX + subId).apply()
    }

    fun entriesToJson(entries: List<ConfigEntry>): JSONArray = JSONArray().apply {
        entries.sortedBy { it.key }.forEach { put(it.toJson()) }
    }

    fun exportJson(entries: List<ConfigEntry>): String = JSONObject().apply {
        put("version", 1)
        put("createdAt", System.currentTimeMillis())
        put("entries", entriesToJson(entries))
    }.toString(2)

    /**
     * 兼容 {entries:[...]} 与顶层数组两种格式；无有效条目时抛异常。
     */
    fun parseSnapshot(raw: String): List<ConfigEntry> {
        val text = raw.trim()
        require(text.isNotEmpty()) { "快照内容为空" }
        val array = if (text.startsWith("[")) {
            JSONArray(text)
        } else {
            val obj = JSONObject(text)
            obj.optJSONArray("entries") ?: throw IllegalArgumentException("快照 JSON 缺少 entries 字段")
        }
        val entries = mutableListOf<ConfigEntry>()
        for (i in 0 until array.length()) {
            array.optJSONObject(i)?.let { ConfigEntry.fromJson(it) }?.let { entries.add(it) }
        }
        require(entries.isNotEmpty()) { "快照 JSON 中没有有效配置项" }
        return entries
    }
}
