package com.github.nrfr.manager

import android.app.ActivityManager
import android.app.IActivityManager
import android.app.IInstrumentationWatcher
import android.app.Instrumentation
import android.app.UiAutomationConnection
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.os.Process
import android.os.ServiceManager
import android.system.Os
import android.telephony.CarrierConfigManager
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.ShizukuBinderWrapper
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val ARG_CALLER_PID = "caller_pid"
private const val ARG_SUB_ID = "sub_id"
private const val ARG_CONFIG = "config"
private const val ARG_RESET = "reset"

private const val RESULT_OK = "ok"
private const val RESULT_PERSISTENT = "persistent"
private const val RESULT_ERROR = "error"

object PrivilegedCarrierConfigRunner {
    data class RunnerResult(
        val persistent: Boolean
    )

    init {
        HiddenApiBypass.addHiddenApiExemptions("L")
        HiddenApiBypass.addHiddenApiExemptions("I")
    }

    private fun resolveInstrFlags(): Int {
        // ActivityManager.INSTR_FLAG_DISABLE_HIDDEN_API_CHECKS = 1 << 3 (8)
        // ActivityManager.INSTR_FLAG_NO_RESTART = 1 << 2 (4)
        val disableHidden = runCatching {
            ActivityManager::class.java.getField("INSTR_FLAG_DISABLE_HIDDEN_API_CHECKS").getInt(null)
        }.getOrDefault(8)
        val noRestart = runCatching {
            ActivityManager::class.java.getField("INSTR_FLAG_NO_RESTART").getInt(null)
        }.getOrDefault(4)
        return disableHidden or noRestart
    }

    fun overrideConfig(context: Context, subId: Int, bundle: PersistableBundle?): RunnerResult {
        val args = Bundle().apply {
            putInt(ARG_CALLER_PID, Process.myPid())
            putInt(ARG_SUB_ID, subId)
            putBoolean(ARG_RESET, bundle == null)
            if (bundle != null) {
                putParcelable(ARG_CONFIG, bundle)
            }
        }

        val activity = checkNotNull(ServiceManager.getService(Context.ACTIVITY_SERVICE)) {
            "ActivityManager service binder unavailable"
        }
        val activityManager = IActivityManager.Stub.asInterface(ShizukuBinderWrapper(activity))
        val component = ComponentName(context, PrivilegedCarrierConfigInstrumentation::class.java)
        val flags = resolveInstrFlags()

        val latch = CountDownLatch(1)
        val resultBundleRef = AtomicReference<Bundle?>()

        val watcher = object : IInstrumentationWatcher.Stub() {
            override fun instrumentationStatus(name: ComponentName?, resultCode: Int, results: Bundle?) {
                // no-op
            }

            override fun instrumentationFinished(name: ComponentName?, resultCode: Int, results: Bundle?) {
                resultBundleRef.set(results)
                latch.countDown()
            }
        }

        val started = activityManager.startInstrumentation(
            component,
            null,
            flags,
            args,
            watcher,
            UiAutomationConnection(),
            0,
            null
        )
        if (!started) {
            throw IllegalStateException("startInstrumentation returned false")
        }

        if (!latch.await(8, TimeUnit.SECONDS)) {
            throw IllegalStateException("Privileged carrier config runner timed out")
        }

        val result = resultBundleRef.get()
            ?: throw IllegalStateException("Privileged carrier config runner returned no result bundle")
        if (!result.getBoolean(RESULT_OK, false)) {
            val err = result.getString(RESULT_ERROR).orEmpty().ifBlank { "Privileged override failed" }
            throw IllegalStateException(err)
        }
        if (!result.containsKey(RESULT_PERSISTENT)) {
            throw IllegalStateException("Privileged carrier config runner returned no persistence status")
        }
        return RunnerResult(persistent = result.getBoolean(RESULT_PERSISTENT, false))
    }
}

class PrivilegedCarrierConfigInstrumentation : Instrumentation() {
    init {
        HiddenApiBypass.addHiddenApiExemptions("L")
        HiddenApiBypass.addHiddenApiExemptions("I")
    }

    override fun onCreate(arguments: Bundle) {
        super.onCreate(arguments)

        if (arguments.getInt(ARG_CALLER_PID, 0) != Process.myPid()) {
            finish(0, Bundle().apply {
                putBoolean(RESULT_OK, false)
                putString(RESULT_ERROR, "Caller PID mismatch")
            })
            return
        }

        val activity = ServiceManager.getService(Context.ACTIVITY_SERVICE)
        val activityManager = IActivityManager.Stub.asInterface(ShizukuBinderWrapper(activity))

        val subId = arguments.getInt(ARG_SUB_ID)
        val bundle = getPersistableBundle(arguments)
        val out = Bundle()
        var delegated = false

        try {
            activityManager.startDelegateShellPermissionIdentity(Os.getuid(), null)
            delegated = true
            try {
                overrideCarrierConfig(subId, bundle, persistent = true)
                out.putBoolean(RESULT_OK, true)
                out.putBoolean(RESULT_PERSISTENT, true)
            } catch (e: SecurityException) {
                if (!isPermissionFailure(e)) throw e
                overrideCarrierConfig(subId, bundle, persistent = false)
                out.putBoolean(RESULT_OK, true)
                out.putBoolean(RESULT_PERSISTENT, false)
            }
        } catch (t: Throwable) {
            out.putBoolean(RESULT_OK, false)
            out.putString(RESULT_ERROR, "${t.javaClass.simpleName}: ${t.message ?: "unknown error"}")
        } finally {
            if (delegated) {
                runCatching { activityManager.stopDelegateShellPermissionIdentity() }
            }
            finish(0, out)
        }
    }

    private fun isPermissionFailure(t: Throwable): Boolean {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is SecurityException) return true
            val msg = cur.message.orEmpty()
            if (msg.contains("Permission Denial", ignoreCase = true) ||
                msg.contains("MODIFY_PHONE_STATE", ignoreCase = true) ||
                msg.contains("not allowed", ignoreCase = true) ||
                msg.contains("cannot be invoked by shell", ignoreCase = true) ||
                msg.contains("Permission denied", ignoreCase = true)
            ) return true
            cur = cur.cause
        }
        return false
    }

    private fun overrideCarrierConfig(
        subId: Int,
        bundle: PersistableBundle?,
        persistent: Boolean
    ) {
        val manager = targetContext.getSystemService(CarrierConfigManager::class.java)
            ?: throw IllegalStateException("CarrierConfigManager unavailable")
        val method = CarrierConfigManager::class.java.getMethod(
            "overrideConfig",
            Int::class.javaPrimitiveType,
            PersistableBundle::class.java,
            Boolean::class.javaPrimitiveType
        )
        try {
            method.invoke(manager, subId, bundle, persistent)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw (e.targetException ?: e)
        }
    }

    private fun getPersistableBundle(arguments: Bundle): PersistableBundle? {
        if (arguments.getBoolean(ARG_RESET)) {
            return null
        }

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments.getParcelable(ARG_CONFIG, PersistableBundle::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments.getParcelable<PersistableBundle>(ARG_CONFIG)
        }
    }
}
