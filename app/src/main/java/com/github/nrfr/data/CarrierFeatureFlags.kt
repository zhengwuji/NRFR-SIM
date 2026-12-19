package com.github.nrfr.data

import com.github.nrfr.R
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType

/**
 * 基于 Android CarrierConfigManager 原生键值的高频实用功能开关。
 * 所有键名均对应 AOSP CarrierConfigManager 常量,免 Root 通过 overrideConfig 生效。
 */
object CarrierFeatureFlags {

    data class FeatureFlag(
        val id: String,
        val titleRes: Int,
        val descRes: Int,
        val entries: List<ConfigEntry>
    )

    const val ID_VOLTE = "volte"
    const val ID_VOWIFI = "vowifi"
    const val ID_NR_5G = "nr_5g"
    const val ID_VONR = "vonr"
    const val ID_HIDE_ROAMING = "hide_roaming"
    const val ID_SHOW_NETWORK_MODE = "show_network_mode"
    const val ID_ROAMING_WIFICALLING = "roaming_wificalling"
    const val ID_IMS_ENHANCE = "ims_enhance"
    const val ID_HIDE_ROAMING_INDICATOR = "hide_roaming_indicator"

    val all: List<FeatureFlag> = listOf(
        FeatureFlag(
            id = ID_VOLTE,
            titleRes = R.string.feature_volte_title,
            descRes = R.string.feature_volte_desc,
            entries = listOf(
                ConfigEntry("carrier_volte_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("editable_enhanced_4g_lte_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("hide_enhanced_4g_lte_bool", ConfigValueType.BOOLEAN, "false"),
                ConfigEntry("carrier_volte_provisioning_required_bool", ConfigValueType.BOOLEAN, "false")
            )
        ),
        FeatureFlag(
            id = ID_VOWIFI,
            titleRes = R.string.feature_vowifi_title,
            descRes = R.string.feature_vowifi_desc,
            entries = listOf(
                ConfigEntry("carrier_wfc_ims_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("editable_wfc_mode_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("editable_wfc_roaming_mode_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_wfc_supports_wifi_only_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_NR_5G,
            titleRes = R.string.feature_5g_title,
            descRes = R.string.feature_5g_desc,
            entries = listOf(
                // 1 = NSA, 2 = SA (CarrierConfigManager.CARRIER_NR_AVAILABILITY_NSA / SA)
                ConfigEntry("carrier_nr_availabilities_int_array", ConfigValueType.INT_ARRAY, "1,2")
            )
        ),
        FeatureFlag(
            id = ID_VONR,
            titleRes = R.string.feature_vonr_title,
            descRes = R.string.feature_vonr_desc,
            entries = listOf(
                ConfigEntry("vonr_enabled_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("vonr_setting_visibility_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_HIDE_ROAMING,
            titleRes = R.string.feature_hide_roaming_title,
            descRes = R.string.feature_hide_roaming_desc,
            entries = listOf(
                ConfigEntry("force_home_network_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_SHOW_NETWORK_MODE,
            titleRes = R.string.feature_network_mode_title,
            descRes = R.string.feature_network_mode_desc,
            entries = listOf(
                ConfigEntry("hide_preferred_network_type_bool", ConfigValueType.BOOLEAN, "false"),
                ConfigEntry("world_phone_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_ROAMING_WIFICALLING,
            titleRes = R.string.feature_vowifi_roaming_title,
            descRes = R.string.feature_vowifi_roaming_desc,
            entries = listOf(
                // Verified against android-36 CarrierConfigManager public constants.
                ConfigEntry("carrier_volte_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_volte_provisioned_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_wfc_ims_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_default_wfc_ims_enabled_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("editable_wfc_roaming_mode_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("use_wfc_home_network_mode_in_roaming_network_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_IMS_ENHANCE,
            titleRes = R.string.feature_ims_enhance_title,
            descRes = R.string.feature_ims_enhance_desc,
            entries = listOf(
                ConfigEntry("carrier_allow_turnoff_ims_bool", ConfigValueType.BOOLEAN, "false"),
                ConfigEntry("carrier_cross_sim_ims_available_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("show_ims_registration_status_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("support_emergency_sms_over_ims_bool", ConfigValueType.BOOLEAN, "true"),
                ConfigEntry("carrier_use_ims_first_for_emergency_bool", ConfigValueType.BOOLEAN, "true")
            )
        ),
        FeatureFlag(
            id = ID_HIDE_ROAMING_INDICATOR,
            titleRes = R.string.feature_hide_roaming_indicator_title,
            descRes = R.string.feature_hide_roaming_indicator_desc,
            entries = listOf(
                ConfigEntry("show_roaming_indicator_bool", ConfigValueType.BOOLEAN, "false")
            )
        )
    )

    val byId: Map<String, FeatureFlag> = all.associateBy { it.id }

    val managedKeys: Set<String> = all.flatMap { flag -> flag.entries.map { it.key } }.toSet()

    data class ScenarioPreset(
        val id: String,
        val titleRes: Int,
        val descRes: Int,
        val countryCode: String,
        val carrierName: String,
        val featureIds: Set<String>
    )

    val scenarios: List<ScenarioPreset> = listOf(
        ScenarioPreset(
            id = "tiktok_jp",
            titleRes = R.string.scenario_tiktok_jp_title,
            descRes = R.string.scenario_tiktok_jp_desc,
            countryCode = "JP",
            carrierName = "NTT docomo",
            featureIds = emptySet()
        ),
        ScenarioPreset(
            id = "tiktok_us",
            titleRes = R.string.scenario_tiktok_us_title,
            descRes = R.string.scenario_tiktok_us_desc,
            countryCode = "US",
            carrierName = "T-Mobile USA",
            featureIds = emptySet()
        ),
        ScenarioPreset(
            id = "samsung_health_us",
            titleRes = R.string.scenario_samsung_health_title,
            descRes = R.string.scenario_samsung_health_desc,
            countryCode = "US",
            carrierName = "AT&T",
            featureIds = emptySet()
        ),
        ScenarioPreset(
            id = "overseas_unlock",
            titleRes = R.string.scenario_overseas_unlock_title,
            descRes = R.string.scenario_overseas_unlock_desc,
            countryCode = "",
            carrierName = "",
            featureIds = setOf(ID_VOLTE, ID_VOWIFI, ID_NR_5G, ID_HIDE_ROAMING, ID_SHOW_NETWORK_MODE)
        )
    )
}
