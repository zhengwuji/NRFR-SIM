package com.github.nrfr.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.manager.PrivilegeBackend
import com.github.nrfr.model.SimCardInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 通知栏快捷磁贴：
 * - 目标卡与模式在设置中配置（SIM1 / SIM2 / 全部，循环方案 / 单方案开关还原）；
 * - 预设方案统一遵循 CarrierProfile.mergeExisting。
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

            val message = try {
                QuickActions.runQuickToggle(
                    context = ctx,
                    mode = AppSettings.getTileMode(ctx),
                    target = AppSettings.getTileTarget(ctx)
                )
            } catch (e: Exception) {
                ctx.getString(R.string.save_failed, e.message ?: "")
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(ctx, message, Toast.LENGTH_SHORT).show()
            }
            refreshTileState()
        }
    }

    private fun refreshTileState() {
        scope.launch {
            val ctx = applicationContext
            val backend = PrivilegeBackend.resolveActiveBackend(ctx)
            val target = AppSettings.getTileTarget(ctx)
            val targets = if (backend != ActiveBackend.NONE) {
                runCatching {
                    QuickActions.selectTargetCards(CarrierConfigManager.getSimCards(ctx), target)
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val primary = targets.firstOrNull()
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
                    targets.any { it.currentConfig.isNotEmpty() } -> {
                        tile.state = Tile.STATE_ACTIVE
                        val code = primary.currentConfig[SimCardInfo.Key.COUNTRY_CODE]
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
                            tile.subtitle = primary.simCountryIso.ifBlank { getString(R.string.tile_inactive_subtitle) }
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
