package com.github.nrfr.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ConfigValueType {
    STRING,
    BOOLEAN,
    INT,
    LONG,
    DOUBLE,
    STRING_ARRAY,
    INT_ARRAY,
    LONG_ARRAY,
    DOUBLE_ARRAY,
    PERSISTABLE_BUNDLE,
    UNSUPPORTED
}

data class ConfigEntry(
    val key: String,
    val type: ConfigValueType,
    val value: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("type", type.name)
        put("value", value)
    }

    companion object {
        fun fromJson(obj: JSONObject): ConfigEntry? {
            val key = obj.optString("key").trim()
            if (key.isEmpty()) return null
            val type = runCatching {
                ConfigValueType.valueOf(obj.optString("type", ConfigValueType.STRING.name))
            }.getOrDefault(ConfigValueType.STRING)
            return ConfigEntry(key = key, type = type, value = obj.optString("value", ""))
        }
    }
}

enum class PersistenceMode {
    UNKNOWN,
    PERSISTENT,
    TEMPORARY
}

data class WriteResult(
    val usedPrivilegedRunner: Boolean,
    val persistent: Boolean,
    val verifiedCountryIso: String = ""
)

/**
 * SIM 卡信息与实时诊断状态。
 */
data class SimCardInfo(
    val slot: Int,
    val subId: Int,
    val carrierName: String,
    val simCountryIso: String = "",
    val networkCountryIso: String = "",
    val simOperator: String = "",
    val simOperatorName: String = "",
    val iccid: String = "",
    val spn: String = "",
    val gid1: String = "",
    val voiceRoaming: Boolean = false,
    val dataRoaming: Boolean = false,
    val networkType: Int = -1,
    val currentConfig: Map<String, String> = emptyMap(),
    val enabledFeatureIds: Set<String> = emptySet(),
    val customOverrides: List<ConfigEntry> = emptyList(),
    val persistenceMode: PersistenceMode = PersistenceMode.UNKNOWN,
    val hasError: Boolean = false,
    val errorMessage: String? = null
) {
    object Key {
        const val COUNTRY_CODE = "country_code"
        const val CARRIER_NAME = "carrier_name"
        const val FEATURES = "features"
        const val CUSTOM_COUNT = "custom_count"
    }

    val displayCarrier: String
        get() = carrierName.ifBlank {
            simOperatorName.ifBlank {
                simOperator.ifBlank { "Sub $subId" }
            }
        }

    val maskedIccid: String
        get() {
            val value = iccid.trim()
            if (value.isEmpty()) return "-"
            if (value.length <= 4) return "****"
            return "****" + value.takeLast(4)
        }
}

data class CarrierProfile(
    val id: String,
    val name: String,
    val countryCode: String = "",
    val carrierName: String = "",
    val featureIds: Set<String> = emptySet(),
    val customEntries: List<ConfigEntry> = emptyList(),
    val mergeExisting: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("countryCode", countryCode)
        put("carrierName", carrierName)
        put("featureIds", JSONArray(featureIds.toList()))
        put("customEntries", JSONArray().apply {
            customEntries.forEach { put(it.toJson()) }
        })
        put("mergeExisting", mergeExisting)
    }

    companion object {
        fun newId(): String = "profile_${UUID.randomUUID()}"

        fun fromJson(obj: JSONObject): CarrierProfile? {
            val name = obj.optString("name").trim()
            if (name.isEmpty()) return null
            val id = obj.optString("id").ifBlank { newId() }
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
            return CarrierProfile(
                id = id,
                name = name,
                countryCode = obj.optString("countryCode", "").uppercase(),
                carrierName = obj.optString("carrierName", ""),
                featureIds = features,
                customEntries = custom,
                mergeExisting = obj.optBoolean("mergeExisting", true)
            )
        }
    }
}
