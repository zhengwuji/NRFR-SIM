package com.github.nrfr.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.github.nrfr.R
import com.github.nrfr.data.ProfileStore
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.manager.PrivilegeBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 通知栏下拉快捷磁贴：
 * - 展示 SIM 1 当前生效的国家码或覆盖状态；
 * - 点击时在「应用快捷方案 ↔ 还原默认」之间一键切换。
 */
class NrfrQuickTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onStartListening() {
        super.onStartListening()
        refreshTileState()
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val ctx = applicationContext
            if (PrivilegeBackend.resolveActiveBackend(ctx) == ActiveBackend.NONE) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(ctx, R.string.tile_backend_unavailable, Toast.LENGTH_SHORT).show()
                }
                refreshTileState()
                return@launch
            }

            val simCards = runCatching { CarrierConfigManager.getSimCards(ctx) }.getOrDefault(emptyList())
            val primary = simCards.firstOrNull()
            if (primary == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(ctx, R.string.no_sim_detected, Toast.LENGTH_SHORT).show()
                }
                refreshTileState()
                return@launch
            }

            try {
                if (primary.currentConfig.isNotEmpty()) {
                    CarrierConfigManager.resetCarrierConfigWithResult(ctx, primary.subId)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(ctx, R.string.config_reset, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val profiles = ProfileStore.loadAll(ctx)
                    val tileId = ProfileStore.getTileProfileId(ctx)
                    val target = profiles.find { it.id == tileId } ?: profiles.firstOrNull()
                    if (target != null) {
                        CarrierConfigManager.applyOverrides(
                            context = ctx,
                            subId = primary.subId,
                            countryCode = target.countryCode,
                            carrierName = target.carrierName,
                            featureIds = target.featureIds,
                            customEntries = target.customEntries,
                            mergeExisting = false
                        )
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                ctx,
                                ctx.getString(R.string.tile_applied_profile, target.name),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    } else {
                        // 未保存自定义方案时默认切换为 JP
                        CarrierConfigManager.applyOverrides(
                            context = ctx,
                            subId = primary.subId,
                            countryCode = "JP",
                            mergeExisting = true
                        )
                        withContext(Dispatchers.Main) {
                            Toast.makeText(ctx, R.string.tile_applied_default_jp, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        ctx,
                        ctx.getString(R.string.save_failed, e.message ?: ""),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            } finally {
                refreshTileState()
            }
        }
    }

    private fun refreshTileState() {
        scope.launch {
            val ctx = applicationContext
            val backend = PrivilegeBackend.resolveActiveBackend(ctx)
            val primary = if (backend != ActiveBackend.NONE) {
                runCatching { CarrierConfigManager.getSimCards(ctx).firstOrNull() }.getOrNull()
            } else {
                null
            }
            withContext(Dispatchers.Main) {
                val tile = qsTile ?: return@withContext
                when {
                    backend == ActiveBackend.NONE -> {
                        tile.state = Tile.STATE_UNAVAILABLE
                        tile.label = getString(R.string.app_name)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            tile.subtitle = getString(R.string.tile_backend_unavailable)
                        }
                    }
                    primary == null -> {
                        tile.state = Tile.STATE_INACTIVE
                        tile.label = getString(R.string.app_name)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            tile.subtitle = getString(R.string.no_sim_detected)
                        }
                    }
                    primary.currentConfig.isNotEmpty() -> {
                        tile.state = Tile.STATE_ACTIVE
                        val code = primary.currentConfig[com.github.nrfr.model.SimCardInfo.Key.COUNTRY_CODE]
                            ?: primary.simCountryIso
                        tile.label = if (code.isNotBlank()) "Nrfr · $code" else getString(R.string.app_name)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            tile.subtitle = getString(R.string.tile_active_subtitle)
                        }
                    }
                    else -> {
                        tile.state = Tile.STATE_INACTIVE
                        tile.label = getString(R.string.app_name)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            tile.subtitle = primary.simCountryIso.ifBlank { getString(R.string.no_override_config) }
                        }
                    }
                }
                tile.updateTile()
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
