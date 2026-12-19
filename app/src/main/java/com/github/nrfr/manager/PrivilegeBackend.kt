package com.github.nrfr.manager

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

enum class ShizukuState {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_DENIED,
    READY
}

enum class ActiveBackend {
    NONE,
    SHIZUKU,
    ROOT
}

/**
 * 统一管理 Shizuku（含 Sui）与原生 Root（su）双特权后端。
 */
object PrivilegeBackend {
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PREF_NAME = "nrfr_backend_prefs"
    private const val KEY_PREFER_ROOT = "prefer_root"

    @Volatile
    private var cachedRootAvailable: Boolean? = null
    private val rootCacheLock = Any()
    private val rootProbeLock = Any()

    fun invalidateRootCache() {
        synchronized(rootCacheLock) {
            cachedRootAvailable = null
        }
    }

    fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun getShizukuState(context: Context): ShizukuState {
        // 注意: Sui（Magisk/KernelSU 模块）不安装 Shizuku APK,但 Shizuku.getBinder() 非空
        if (Shizuku.getBinder() != null) {
            return if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuState.READY
            } else {
                ShizukuState.PERMISSION_DENIED
            }
        }
        return if (isShizukuInstalled(context)) {
            ShizukuState.NOT_RUNNING
        } else {
            ShizukuState.NOT_INSTALLED
        }
    }

    fun isPreferRoot(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PREFER_ROOT, false)

    fun setPreferRoot(context: Context, preferRoot: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PREFER_ROOT, preferRoot)
            .apply()
        invalidateRootCache()
    }

    /** 快速检查系统是否存在 su 二进制（不触发授权弹窗）。 */
    fun hasSuBinary(): Boolean {
        val paths = listOf(
            "/product/bin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su",
            "/vendor/bin/su"
        )
        return paths.any { File(it).canExecute() } ||
            (System.getenv("PATH")?.split(":")?.any { File(it, "su").canExecute() } == true)
    }

    /** 实际探测 su 权限是否已授予（会触发 su 授权弹窗，应在 IO 线程调用）。 */
    fun probeRootAccess(forceRefresh: Boolean = false): Boolean {
        if (!forceRefresh) {
            synchronized(rootCacheLock) {
                cachedRootAvailable?.let { return it }
            }
        }
        synchronized(rootProbeLock) {
            if (!forceRefresh) {
                synchronized(rootCacheLock) {
                    cachedRootAvailable?.let { return it }
                }
            }
            val ok = try {
                val process = ProcessBuilder("su", "-c", "id")
                    .redirectErrorStream(true)
                    .start()
                val finished = process.waitFor(5, TimeUnit.SECONDS)
                if (!finished) {
                    process.destroyForcibly()
                    false
                } else {
                    val out = process.inputStream.bufferedReader().readText()
                    process.exitValue() == 0 && out.contains("uid=0")
                }
            } catch (_: Exception) {
                false
            }
            synchronized(rootCacheLock) {
                cachedRootAvailable = ok
            }
            return ok
        }
    }

    fun resolveActiveBackend(context: Context): ActiveBackend {
        val preferRoot = isPreferRoot(context)
        if (preferRoot) {
            val cached = synchronized(rootCacheLock) { cachedRootAvailable }
            if (cached == true) return ActiveBackend.ROOT
            // 缓存为空时必须先完成 Root 探测，避免磁贴/后台任务静默回退到 Shizuku。
            if (cached == null && probeRootAccess()) return ActiveBackend.ROOT
        }
        if (getShizukuState(context) == ShizukuState.READY) return ActiveBackend.SHIZUKU
        return ActiveBackend.NONE
    }
}
