package com.github.nrfr.manager

import com.github.nrfr.model.ConfigEntry

enum class ConfigDiffKind {
    ADDED,
    MODIFIED,
    REMOVED
}

data class ConfigDiffItem(
    val key: String,
    val kind: ConfigDiffKind,
    val baseline: ConfigEntry?,
    val current: ConfigEntry?
)

/**
 * 计算「当前生效配置 vs 原始快照/默认配置」的纯函数差异。
 * baseline 为原始快照或系统默认，current 为当前生效配置。
 * - ADDED: 当前存在、基线不存在
 * - REMOVED: 基线存在、当前不存在
 * - MODIFIED: 键存在但类型或值不同
 */
object CarrierConfigDiff {
    fun diff(
        baseline: List<ConfigEntry>,
        current: List<ConfigEntry>
    ): List<ConfigDiffItem> = diff(
        baseline.associateBy { it.key },
        current.associateBy { it.key }
    )

    fun diff(
        baseline: Map<String, ConfigEntry>,
        current: Map<String, ConfigEntry>
    ): List<ConfigDiffItem> {
        val keys = (baseline.keys + current.keys).sorted()
        val out = mutableListOf<ConfigDiffItem>()
        for (key in keys) {
            val b = baseline[key]
            val c = current[key]
            when {
                b == null && c != null -> out += ConfigDiffItem(key, ConfigDiffKind.ADDED, null, c)
                b != null && c == null -> out += ConfigDiffItem(key, ConfigDiffKind.REMOVED, b, null)
                b != null && c != null && (b.type != c.type || b.value != c.value) ->
                    out += ConfigDiffItem(key, ConfigDiffKind.MODIFIED, b, c)
            }
        }
        return out
    }

    fun mergeWithBaseline(baseline: List<ConfigEntry>, overrides: List<ConfigEntry>): List<ConfigEntry> {
        val map = LinkedHashMap<String, ConfigEntry>()
        baseline.forEach { map[it.key] = it }
        overrides.forEach { map[it.key] = it }
        return map.values.sortedBy { it.key }
    }
}
