package com.github.nrfr.service

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.PrivilegeBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 轻量快捷方式分发 Activity：不展示界面，执行后立即关闭。
 *
 * 静态/动态快捷方式由桌面启动器（不同 UID）拉起，因此该 Activity 必须导出；
 * 为安全起见只接受白名单内的 Action，未知 Action 不执行任何操作直接退出。
 */
class ShortcutActionActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = intent?.action
        if (action !in ALLOWED_ACTIONS) {
            finish()
            return
        }
        val profileId = intent?.getStringExtra(ShortcutHelper.EXTRA_PROFILE_ID).orEmpty()
        val appContext = applicationContext

        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                val backend = PrivilegeBackend.resolveActiveBackend(appContext)
                if (backend == ActiveBackend.NONE) {
                    return@withContext appContext.getString(R.string.tile_backend_unavailable)
                }
                runCatching {
                    when (action) {
                        ShortcutHelper.ACTION_SHORTCUT_APPLY_PROFILE ->
                            QuickActions.applyProfileById(
                                appContext,
                                profileId,
                                AppSettings.getTileTarget(appContext)
                            )
                        ShortcutHelper.ACTION_SHORTCUT_CYCLE ->
                            QuickActions.runQuickToggle(
                                appContext,
                                AppSettings.TILE_MODE_CYCLE,
                                AppSettings.getTileTarget(appContext)
                            )
                        ShortcutHelper.ACTION_SHORTCUT_RESET ->
                            QuickActions.resetCurrent(
                                appContext,
                                AppSettings.getTileTarget(appContext)
                            )
                        ShortcutHelper.ACTION_SHORTCUT_TOGGLE ->
                            QuickActions.runQuickToggle(
                                appContext,
                                AppSettings.getTileMode(appContext),
                                AppSettings.getTileTarget(appContext)
                            )
                        else -> appContext.getString(R.string.save_failed, "unknown shortcut action")
                    }
                }.getOrElse { e ->
                    appContext.getString(R.string.save_failed, e.message ?: "")
                }
            }
            Toast.makeText(appContext, message, Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private companion object {
        val ALLOWED_ACTIONS = setOf(
            ShortcutHelper.ACTION_SHORTCUT_APPLY_PROFILE,
            ShortcutHelper.ACTION_SHORTCUT_CYCLE,
            ShortcutHelper.ACTION_SHORTCUT_RESET,
            ShortcutHelper.ACTION_SHORTCUT_TOGGLE
        )
    }
}
