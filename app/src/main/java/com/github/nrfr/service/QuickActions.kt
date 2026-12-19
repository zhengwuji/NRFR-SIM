package com.github.nrfr.service

import android.content.Context
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.data.ProfileStore
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.model.CarrierProfile
import com.github.nrfr.model.SimCardInfo

/**
 * 快捷磁贴与 App Shortcut 共用的执行逻辑。
 */
object QuickActions {

    fun selectTargetCards(cards: List<SimCardInfo>, target: String): List<SimCardInfo> {
        if (cards.isEmpty()) return emptyList()
        return when (target) {
            AppSettings.TILE_TARGET_ALL -> cards
            AppSettings.TILE_TARGET_SIM2 -> cards.filter { it.slot == 2 }.ifEmpty { listOf(cards.last()) }
            else -> cards.filter { it.slot == 1 }.ifEmpty { listOf(cards.first()) }
        }
    }

    /**
     * 单方案开关还原：任一目标卡已有覆盖时全部还原，否则对所有目标卡应用当前方案。
     * 多方案循环：按 ProfileStore 顺序循环应用，目标卡全部应用同一方案。
     */
    fun runQuickToggle(context: Context, mode: String, target: String): String {
        val cards = CarrierConfigManager.getSimCards(context)
        val targets = selectTargetCards(cards, target)
        if (targets.isEmpty()) return context.getString(R.string.no_sim_detected)

        val profiles = ProfileStore.loadAll(context)
        val tileId = ProfileStore.getTileProfileId(context)
        val selectedProfile = profiles.find { it.id == tileId } ?: profiles.firstOrNull()
        val hasOverride = targets.any { it.currentConfig.isNotEmpty() }

        if (mode == AppSettings.TILE_MODE_TOGGLE && hasOverride) {
            return resetTargets(context, targets)
        }

        if (mode == AppSettings.TILE_MODE_CYCLE && profiles.size > 1) {
            val index = Math.floorMod(AppSettings.getTileCycleIndex(context), profiles.size)
            val profile = profiles[index]
            applyProfileToTargets(context, targets, profile)
            AppSettings.setTileCycleIndex(context, (index + 1) % profiles.size)
            return context.getString(R.string.tile_applied_profile, profile.name)
        }

        if (mode == AppSettings.TILE_MODE_CYCLE && profiles.size == 1 && hasOverride) {
            // 只有一个方案时可循环回未应用状态
            return resetTargets(context, targets)
        }

        if (selectedProfile != null) {
            applyProfileToTargets(context, targets, selectedProfile)
            return context.getString(R.string.tile_applied_profile, selectedProfile.name)
        }

        val fallback = CarrierProfile(
            id = "",
            name = "JP",
            countryCode = "JP",
            mergeExisting = true
        )
        applyProfileToTargets(context, targets, fallback)
        return context.getString(R.string.tile_applied_default_jp)
    }

    fun resetCurrent(context: Context, target: String): String {
        val cards = CarrierConfigManager.getSimCards(context)
        val targets = selectTargetCards(cards, target)
        if (targets.isEmpty()) return context.getString(R.string.no_sim_detected)
        return resetTargets(context, targets)
    }

    fun applyProfileById(context: Context, profileId: String, target: String): String {
        val cards = CarrierConfigManager.getSimCards(context)
        val targets = selectTargetCards(cards, target)
        if (targets.isEmpty()) return context.getString(R.string.no_sim_detected)
        val profile = ProfileStore.loadAll(context).find { it.id == profileId }
            ?: return context.getString(R.string.shortcut_profile_missing)
        applyProfileToTargets(context, targets, profile)
        return context.getString(R.string.tile_applied_profile, profile.name)
    }

    private fun resetTargets(context: Context, targets: List<SimCardInfo>): String {
        targets.forEach { card ->
            CarrierConfigManager.resetCarrierConfigWithResult(
                context = context,
                subId = card.subId,
                iccid = card.iccid,
                slot = card.slot
            )
        }
        return context.getString(R.string.config_reset)
    }

    private fun applyProfileToTargets(
        context: Context,
        targets: List<SimCardInfo>,
        profile: CarrierProfile
    ) {
        targets.forEach { card ->
            CarrierConfigManager.applyOverrides(
                context = context,
                subId = card.subId,
                countryCode = profile.countryCode,
                carrierName = profile.carrierName,
                featureIds = profile.featureIds,
                customEntries = profile.customEntries,
                mergeExisting = profile.mergeExisting,
                profileId = profile.id.takeIf { it.isNotBlank() },
                iccid = card.iccid,
                slot = card.slot
            )
        }
    }
}
