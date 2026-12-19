package com.github.nrfr.service

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import com.github.nrfr.R
import com.github.nrfr.data.ProfileStore

/**
 * 动态 App Shortcuts：为已保存方案生成“一键应用”快捷方式。
 */
object ShortcutHelper {
    const val ACTION_SHORTCUT_TOGGLE = "com.github.nrfr.action.SHORTCUT_TOGGLE"
    const val ACTION_SHORTCUT_CYCLE = "com.github.nrfr.action.SHORTCUT_CYCLE"
    const val ACTION_SHORTCUT_RESET = "com.github.nrfr.action.SHORTCUT_RESET"
    const val ACTION_SHORTCUT_APPLY_PROFILE = "com.github.nrfr.action.SHORTCUT_APPLY_PROFILE"
    const val EXTRA_PROFILE_ID = "profile_id"

    fun refreshDynamicShortcuts(context: Context) {
        val manager = context.getSystemService(ShortcutManager::class.java) ?: return
        // 为 3 个静态快捷方式（打开主界面 / 切换方案 / 还原）预留位置
        val maxCount = (manager.maxShortcutCountPerActivity - 3).coerceAtLeast(0)
        val profiles = ProfileStore.loadAll(context).take(maxCount)
        val shortcuts = profiles.map { profile ->
            ShortcutInfo.Builder(context, "nrfr_profile_${profile.id}")
                .setShortLabel(profile.name.take(12))
                .setLongLabel(context.getString(R.string.shortcut_apply_named, profile.name))
                .setIcon(Icon.createWithResource(context, R.drawable.ic_launcher_foreground))
                .setIntent(
                    Intent(context, ShortcutActionActivity::class.java)
                        .setAction(ACTION_SHORTCUT_APPLY_PROFILE)
                        .putExtra(EXTRA_PROFILE_ID, profile.id)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                )
                .build()
        }
        runCatching { manager.dynamicShortcuts = shortcuts }
    }
}
