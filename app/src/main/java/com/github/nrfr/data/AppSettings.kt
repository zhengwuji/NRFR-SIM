package com.github.nrfr.data

import android.content.Context

/**
 * 应用级开关与自动化设置。所有开关默认关闭，避免静默改变用户配置。
 */
object AppSettings {
    private const val PREF_NAME = "nrfr_app_settings_v1"

    const val KEY_AUTO_REPLAY = "auto_replay_enabled"
    const val KEY_AUTOMATION_ENABLED = "external_automation_enabled"
    const val KEY_AUTOMATION_TOKEN = "external_automation_token"
    const val KEY_TILE_TARGET = "tile_target"
    const val KEY_TILE_MODE = "tile_mode"
    const val KEY_TILE_CYCLE_INDEX = "tile_cycle_index"
    const val KEY_LAST_AUTOMATION_RESULT = "last_automation_result"

    const val TILE_TARGET_SIM1 = "sim1"
    const val TILE_TARGET_SIM2 = "sim2"
    const val TILE_TARGET_ALL = "all"

    const val TILE_MODE_CYCLE = "cycle"
    const val TILE_MODE_TOGGLE = "toggle"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun isAutoReplayEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_REPLAY, false)

    fun setAutoReplayEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_REPLAY, enabled).apply()
    }

    fun isAutomationEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTOMATION_ENABLED, false)

    fun setAutomationEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTOMATION_ENABLED, enabled).apply()
    }

    fun getAutomationToken(context: Context): String =
        prefs(context).getString(KEY_AUTOMATION_TOKEN, "").orEmpty()

    fun setAutomationToken(context: Context, token: String) {
        prefs(context).edit().putString(KEY_AUTOMATION_TOKEN, token.trim()).apply()
    }

    fun getTileTarget(context: Context): String =
        prefs(context).getString(KEY_TILE_TARGET, TILE_TARGET_SIM1) ?: TILE_TARGET_SIM1

    fun setTileTarget(context: Context, target: String) {
        val normalized = when (target) {
            TILE_TARGET_SIM2, TILE_TARGET_ALL -> target
            else -> TILE_TARGET_SIM1
        }
        prefs(context).edit().putString(KEY_TILE_TARGET, normalized).apply()
    }

    fun getTileMode(context: Context): String {
        val mode = prefs(context).getString(KEY_TILE_MODE, TILE_MODE_CYCLE)
        return if (mode == TILE_MODE_TOGGLE) TILE_MODE_TOGGLE else TILE_MODE_CYCLE
    }

    fun setTileMode(context: Context, mode: String) {
        val normalized = if (mode == TILE_MODE_TOGGLE) TILE_MODE_TOGGLE else TILE_MODE_CYCLE
        prefs(context).edit().putString(KEY_TILE_MODE, normalized).apply()
    }

    fun getTileCycleIndex(context: Context): Int =
        prefs(context).getInt(KEY_TILE_CYCLE_INDEX, 0)

    fun setTileCycleIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_TILE_CYCLE_INDEX, index).apply()
    }

    fun getLastAutomationResult(context: Context): String =
        prefs(context).getString(KEY_LAST_AUTOMATION_RESULT, "").orEmpty()

    fun setLastAutomationResult(context: Context, result: String) {
        prefs(context).edit().putString(KEY_LAST_AUTOMATION_RESULT, result).apply()
    }
}
