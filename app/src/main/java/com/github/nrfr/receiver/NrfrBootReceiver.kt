package com.github.nrfr.receiver

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.github.nrfr.R
import com.github.nrfr.data.AppSettings
import com.github.nrfr.data.OverrideStore
import com.github.nrfr.data.ProfileStore
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.manager.PrivilegeBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 开机 / 运营商配置变化后，按 ICCID 查找绑定的方案并自动重新下发。
 * 默认关闭；需用户在设置中显式开启。带 4 秒防抖和进程内互斥保护。
 */
class NrfrBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != ACTION_CARRIER_CONFIG_CHANGED
        ) return

        if (!AppSettings.isAutoReplayEnabled(context)) return

        val appContext = context.applicationContext
        val now = System.currentTimeMillis()
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val last = prefs.getLong(KEY_LAST_RUN, 0L)
        if (now - last < DEBOUNCE_MS) return
        if (!running.compareAndSet(false, true)) return
        prefs.edit().putLong(KEY_LAST_RUN, now).apply()

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                replay(appContext)
            } catch (_: Throwable) {
                notifyQuiet(appContext, appContext.getString(R.string.auto_replay_failed_notification))
            } finally {
                running.set(false)
                runCatching { pending.finish() }
            }
        }
    }

    private fun replay(context: Context) {
        val backend = PrivilegeBackend.resolveActiveBackend(context)
        if (backend == ActiveBackend.NONE) {
            if (hasPendingBindings(context)) {
                notifyQuiet(context, context.getString(R.string.auto_replay_no_backend_notification))
            }
            return
        }

        val cards = CarrierConfigManager.getSimCards(context)
        if (cards.isEmpty()) return
        val profiles = ProfileStore.loadAll(context)
        var applied = 0
        var failed = 0

        for (card in cards) {
            val boundId = OverrideStore.getBoundProfileId(context, card.subId, card.iccid, card.slot)
            val profile = profiles.find { it.id == boundId }
            val stored = OverrideStore.loadForCard(
                context,
                card.subId,
                card.iccid,
                card.slot
            )
            val hasStoredOverride =
                stored.countryCode.isNotBlank() ||
                    stored.carrierName.isNotBlank() ||
                    stored.featureIds.isNotEmpty() ||
                    stored.customEntries.isNotEmpty()

            try {
                when {
                    profile != null -> {
                        CarrierConfigManager.applyOverrides(
                            context = context,
                            subId = card.subId,
                            countryCode = profile.countryCode,
                            carrierName = profile.carrierName,
                            featureIds = profile.featureIds,
                            customEntries = profile.customEntries,
                            mergeExisting = profile.mergeExisting,
                            profileId = profile.id,
                            iccid = card.iccid,
                            slot = card.slot
                        )
                        applied++
                    }
                    hasStoredOverride -> {
                        CarrierConfigManager.applyOverrides(
                            context = context,
                            subId = card.subId,
                            countryCode = stored.countryCode,
                            carrierName = stored.carrierName,
                            featureIds = stored.featureIds,
                            customEntries = stored.customEntries,
                            mergeExisting = stored.mergeExisting,
                            profileId = stored.profileId,
                            iccid = card.iccid,
                            slot = card.slot
                        )
                        applied++
                    }
                }
            } catch (_: Throwable) {
                failed++
            }
        }

        if (applied > 0) {
            notifyQuiet(context, context.getString(R.string.auto_replay_applied_notification, applied))
        } else if (failed > 0) {
            notifyQuiet(context, context.getString(R.string.auto_replay_failed_notification))
        }
    }

    private fun hasPendingBindings(context: Context): Boolean {
        val prefs = context.getSharedPreferences(OverrideStore.PREF_NAME, Context.MODE_PRIVATE)
        return prefs.all.keys.any { it.startsWith("binding_") && prefs.getString(it, null) != null }
    }

    private fun notifyQuiet(context: Context, text: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.auto_replay_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        const val ACTION_CARRIER_CONFIG_CHANGED = "android.telephony.action.CARRIER_CONFIG_CHANGED"
        private const val PREFS_NAME = "nrfr_boot_receiver"
        private const val KEY_LAST_RUN = "last_run_ms"
        private const val DEBOUNCE_MS = 4_000L
        private const val CHANNEL_ID = "nrfr_auto_replay"
        private const val NOTIFICATION_ID = 1300
        private val running = AtomicBoolean(false)
    }
}
