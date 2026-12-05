package com.github.nrfr.manager

import android.os.IBinder
import android.os.PersistableBundle
import android.os.ServiceManager
import android.telephony.TelephonyFrameworkInitializer
import android.util.Base64
import com.android.internal.telephony.ICarrierConfigLoader
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import org.json.JSONArray
import org.json.JSONObject
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * 原生 Root 后端辅助进程入口:
 * 通过 `su -c "CLASSPATH=<apk> app_process / com.github.nrfr.manager.RootCarrierConfigCli ..."`
 * 在 uid=0 进程中直接调用 ICarrierConfigLoader,无需安装 Shizuku。
 */
object RootCarrierConfigCli {
    const val OUTPUT_PREFIX = "NRFR_ROOT_JSON:"

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            runCatching {
                HiddenApiBypass.addHiddenApiExemptions("L")
                HiddenApiBypass.addHiddenApiExemptions("I")
            }
            if (args.isEmpty()) {
                emitError("missing command")
                return
            }
            when (args[0]) {
                "get" -> {
                    val subId = args.getOrNull(1)?.toIntOrNull()
                        ?: throw IllegalArgumentException("invalid subId")
                    val pkg = args.getOrNull(2).orEmpty().ifBlank { "com.android.shell" }
                    val bundle = loadConfig(subId, pkg)
                    val out = JSONObject().apply {
                        put("ok", true)
                        put("entries", bundleToJsonArray(bundle))
                    }
                    println(OUTPUT_PREFIX + out.toString())
                }
                "override" -> {
                    val subId = args.getOrNull(1)?.toIntOrNull()
                        ?: throw IllegalArgumentException("invalid subId")
                    val payloadB64 = args.getOrNull(2)
                        ?: throw IllegalArgumentException("missing payload")
                    val jsonStr = String(Base64.decode(payloadB64, Base64.NO_WRAP), StandardCharsets.UTF_8)
                    val bundle = jsonToBundle(JSONArray(jsonStr))
                    val persistent = applyOverride(subId, bundle)
                    val out = JSONObject().apply {
                        put("ok", true)
                        put("persistent", persistent)
                    }
                    println(OUTPUT_PREFIX + out.toString())
                }
                "reset" -> {
                    val subId = args.getOrNull(1)?.toIntOrNull()
                        ?: throw IllegalArgumentException("invalid subId")
                    val persistent = applyOverride(subId, null)
                    val out = JSONObject().apply {
                        put("ok", true)
                        put("persistent", persistent)
                    }
                    println(OUTPUT_PREFIX + out.toString())
                }
                else -> emitError("unknown command: ${args[0]}")
            }
        } catch (t: Throwable) {
            emitError("${t.javaClass.simpleName}: ${t.message ?: "unknown error"}")
        }
    }

    private fun getLoader(): ICarrierConfigLoader {
        val binder: IBinder = runCatching {
            TelephonyFrameworkInitializer
                .getTelephonyServiceManager()
                .carrierConfigServiceRegisterer
                .get()
        }.getOrNull() ?: ServiceManager.getService("carrier_config")
            ?: throw IllegalStateException("carrier_config binder unavailable")
        return ICarrierConfigLoader.Stub.asInterface(binder)
    }

    private fun loadConfig(subId: Int, pkg: String): PersistableBundle? {
        val loader = getLoader()
        return try {
            loader.getConfigForSubId(subId, pkg)
        } catch (_: Throwable) {
            loader.getConfigForSubIdWithFeature(subId, pkg, null)
        }
    }

    private fun applyOverride(subId: Int, bundle: PersistableBundle?): Boolean {
        val loader = getLoader()
        return try {
            loader.overrideConfig(subId, bundle, true)
            true
        } catch (_: SecurityException) {
            loader.overrideConfig(subId, bundle, false)
            false
        }
    }

    private fun emitError(message: String) {
        val out = JSONObject().apply {
            put("ok", false)
            put("error", message)
        }
        println(OUTPUT_PREFIX + out.toString())
    }

    internal fun bundleToJsonArray(bundle: PersistableBundle?): JSONArray {
        val arr = JSONArray()
        if (bundle == null) return arr
        for (key in bundle.keySet().sorted()) {
            @Suppress("DEPRECATION")
            val raw = bundle.get(key) ?: continue
            val (type, valueStr) = when (raw) {
                is Boolean -> ConfigValueType.BOOLEAN to raw.toString()
                is Int -> ConfigValueType.INT to raw.toString()
                is String -> ConfigValueType.STRING to raw
                is Array<*> -> ConfigValueType.STRING_ARRAY to raw.joinToString(",") { it?.toString().orEmpty() }
                is IntArray -> ConfigValueType.INT_ARRAY to raw.joinToString(",")
                else -> ConfigValueType.STRING to raw.toString()
            }
            arr.put(
                JSONObject().apply {
                    put("key", key)
                    put("type", type.name)
                    put("value", valueStr)
                }
            )
        }
        return arr
    }

    internal fun jsonToBundle(arr: JSONArray): PersistableBundle {
        val bundle = PersistableBundle()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val entry = ConfigEntry.fromJson(obj) ?: continue
            putEntryIntoBundle(bundle, entry)
        }
        return bundle
    }

    internal fun putEntryIntoBundle(bundle: PersistableBundle, entry: ConfigEntry) {
        when (entry.type) {
            ConfigValueType.STRING -> bundle.putString(entry.key, entry.value)
            ConfigValueType.BOOLEAN -> bundle.putBoolean(
                entry.key,
                entry.value.equals("true", ignoreCase = true) || entry.value == "1"
            )
            ConfigValueType.INT -> {
                val parsed = entry.value.trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid integer for ${entry.key}: ${entry.value}")
                bundle.putInt(entry.key, parsed)
            }
            ConfigValueType.STRING_ARRAY -> {
                val items = if (entry.value.isBlank()) {
                    emptyArray()
                } else {
                    entry.value.split(",").map { it.trim() }.toTypedArray()
                }
                bundle.putStringArray(entry.key, items)
            }
            ConfigValueType.INT_ARRAY -> {
                val items = if (entry.value.isBlank()) {
                    IntArray(0)
                } else {
                    entry.value.split(",").map {
                        it.trim().toIntOrNull()
                            ?: throw IllegalArgumentException("Invalid int array item for ${entry.key}: $it")
                    }.toIntArray()
                }
                bundle.putIntArray(entry.key, items)
            }
        }
    }

    /** App 进程侧调用 su 运行本 CLI。 */
    internal fun execute(apkPath: String, vararg cliArgs: String): JSONObject {
        val escapedApk = apkPath.replace("'", "'\\''")
        val escapedArgs = cliArgs.joinToString(" ") { arg ->
            "'" + arg.replace("'", "'\\''") + "'"
        }
        val cmd = "CLASSPATH='$escapedApk' app_process -Djava.class.path='$escapedApk' / ${RootCarrierConfigCli::class.java.name} $escapedArgs"
        val process = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(12, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            throw IllegalStateException("Root command timed out")
        }
        val output = process.inputStream.bufferedReader().readText()
        val jsonLine = output.lineSequence()
            .firstOrNull { it.startsWith(OUTPUT_PREFIX) }
            ?.removePrefix(OUTPUT_PREFIX)
            ?: throw IllegalStateException("Root execution failed: ${output.take(300)}")
        val obj = JSONObject(jsonLine)
        if (!obj.optBoolean("ok", false)) {
            throw IllegalStateException(obj.optString("error", "Root command failed"))
        }
        return obj
    }
}
