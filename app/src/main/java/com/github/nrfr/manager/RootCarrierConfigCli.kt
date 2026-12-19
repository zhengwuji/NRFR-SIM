package com.github.nrfr.manager

import android.os.Build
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
import java.lang.reflect.InvocationTargetException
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
                        ?: throw IllegalStateException("No carrier config for subId=$subId")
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
                "refresh" -> {
                    val subId = args.getOrNull(1)?.toIntOrNull()
                        ?: throw IllegalArgumentException("invalid subId")
                    notifyConfigChanged(subId)
                    val out = JSONObject().apply {
                        put("ok", true)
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

    /**
     * Android 13+ 的 getConfigForSubIdWithFeature 对 callingPackage / featureId 校验更严格，
     * 依次尝试原始包名、shell 包名以及 null/非 null feature，最后回退旧接口。
     */
    private fun loadConfig(subId: Int, pkg: String): PersistableBundle? {
        val loader = getLoader()
        val packages = listOf(pkg, "com.android.shell", "com.android.phone").filter { it.isNotBlank() }.distinct()
        val errors = mutableListOf<Throwable>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            for (candidate in packages) {
                for (feature in listOf<String?>(null, candidate)) {
                    try {
                        loader.getConfigForSubIdWithFeature(subId, candidate, feature)?.let { return it }
                    } catch (t: Throwable) {
                        errors.add(t)
                    }
                }
            }
        }
        for (candidate in packages) {
            try {
                loader.getConfigForSubId(subId, candidate)?.let { return it }
            } catch (t: Throwable) {
                errors.add(t)
            }
        }
        if (errors.isNotEmpty()) {
            val last = errors.last()
            throw IllegalStateException(
                "All carrier config load fallbacks failed: ${last.javaClass.simpleName}: ${last.message}",
                last
            )
        }
        return null
    }

    private fun notifyConfigChanged(subId: Int) {
        val loader = getLoader()
        val method = loader.javaClass.methods.firstOrNull {
            it.name == "notifyConfigChangedForSubId" &&
                it.parameterTypes.size == 1 &&
                (it.parameterTypes[0] == Int::class.javaPrimitiveType || it.parameterTypes[0] == Integer::class.java)
        } ?: throw UnsupportedOperationException("notifyConfigChangedForSubId is unavailable on this device")
        try {
            method.invoke(loader, subId)
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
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
            val raw = runCatching { bundle.get(key) }.getOrNull() ?: continue
            arr.put(rawValueToEntry(key, raw).toJson())
        }
        return arr
    }

    private fun rawValueToEntry(key: String, raw: Any): ConfigEntry = when (raw) {
        is Boolean -> ConfigEntry(key, ConfigValueType.BOOLEAN, raw.toString())
        is Int -> ConfigEntry(key, ConfigValueType.INT, raw.toString())
        is Long -> ConfigEntry(key, ConfigValueType.LONG, raw.toString())
        is Double -> ConfigEntry(key, ConfigValueType.DOUBLE, raw.toString())
        is String -> ConfigEntry(key, ConfigValueType.STRING, raw)
        is Array<*> -> ConfigEntry(
            key,
            ConfigValueType.STRING_ARRAY,
            JSONArray().apply {
                raw.forEach { item -> put(if (item == null) JSONObject.NULL else item.toString()) }
            }.toString()
        )
        is IntArray -> ConfigEntry(
            key,
            ConfigValueType.INT_ARRAY,
            JSONArray().apply { raw.forEach { put(it) } }.toString()
        )
        is LongArray -> ConfigEntry(
            key,
            ConfigValueType.LONG_ARRAY,
            JSONArray().apply { raw.forEach { put(it) } }.toString()
        )
        is DoubleArray -> ConfigEntry(
            key,
            ConfigValueType.DOUBLE_ARRAY,
            JSONArray().apply { raw.forEach { put(it) } }.toString()
        )
        is PersistableBundle -> ConfigEntry(
            key,
            ConfigValueType.PERSISTABLE_BUNDLE,
            bundleToJsonArray(raw).toString()
        )
        else -> ConfigEntry(key, ConfigValueType.UNSUPPORTED, raw.javaClass.name)
    }

    internal fun jsonToBundle(arr: JSONArray): PersistableBundle {
        val bundle = PersistableBundle()
        jsonToEntries(arr).forEach { putEntryIntoBundle(bundle, it) }
        return bundle
    }

    internal fun entriesToJson(entries: List<ConfigEntry>): JSONArray =
        JSONArray().apply { entries.forEach { put(it.toJson()) } }

    internal fun jsonToEntries(arr: JSONArray): List<ConfigEntry> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            ConfigEntry.fromJson(obj)?.let { add(it) }
        }
    }

    internal fun parseStringArray(value: String): Array<String> {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return emptyArray()
        if (trimmed.startsWith("[")) {
            return try {
                val arr = JSONArray(trimmed)
                buildList {
                    for (i in 0 until arr.length()) {
                        add(if (arr.isNull(i)) "" else arr.optString(i, ""))
                    }
                }.toTypedArray()
            } catch (_: Throwable) {
                legacySplit(trimmed)
            }
        }
        return legacySplit(trimmed)
    }

    private fun legacySplit(value: String): Array<String> =
        value.split(",").map { it.trim() }.toTypedArray()

    internal fun parseIntArray(value: String): IntArray {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return IntArray(0)
        if (trimmed.startsWith("[")) {
            return try {
                val arr = JSONArray(trimmed)
                IntArray(arr.length()) { i ->
                    arr.optInt(i).also {
                        if (arr.isNull(i)) throw IllegalArgumentException("null int at $i")
                    }
                }
            } catch (e: Throwable) {
                if (e is IllegalArgumentException && e.message?.contains("null int") == true) throw e
                legacyIntArray(trimmed)
            }
        }
        return legacyIntArray(trimmed)
    }

    private fun legacyIntArray(value: String): IntArray =
        value.split(",").map {
            it.trim().toIntOrNull() ?: throw IllegalArgumentException("Invalid int array item: $it")
        }.toIntArray()

    internal fun parseLongArray(value: String): LongArray {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return LongArray(0)
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            return LongArray(arr.length()) { i ->
                if (arr.isNull(i)) throw IllegalArgumentException("null long at $i")
                arr.optLong(i).also {
                    if (arr.opt(i) != null && it == 0L && arr.optString(i).toLongOrNull() == null) {
                        throw IllegalArgumentException("Invalid long array item: ${arr.opt(i)}")
                    }
                }
            }
        }
        return trimmed.split(",").map {
            it.trim().toLongOrNull() ?: throw IllegalArgumentException("Invalid long array item: $it")
        }.toLongArray()
    }

    internal fun parseDoubleArray(value: String): DoubleArray {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return DoubleArray(0)
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            return DoubleArray(arr.length()) { i ->
                if (arr.isNull(i)) throw IllegalArgumentException("null double at $i")
                arr.optDouble(i).also {
                    if (arr.opt(i) != null && it.isNaN() && arr.optString(i).toDoubleOrNull()?.isNaN() != false) {
                        throw IllegalArgumentException("Invalid double array item: ${arr.opt(i)}")
                    }
                }
            }
        }
        return trimmed.split(",").map {
            it.trim().toDoubleOrNull() ?: throw IllegalArgumentException("Invalid double array item: $it")
        }.toDoubleArray()
    }

    internal fun putEntryIntoBundle(bundle: PersistableBundle, entry: ConfigEntry) {
        when (entry.type) {
            ConfigValueType.STRING -> bundle.putString(entry.key, entry.value)
            ConfigValueType.BOOLEAN -> bundle.putBoolean(
                entry.key,
                entry.value.trim().equals("true", ignoreCase = true) || entry.value.trim() == "1"
            )
            ConfigValueType.INT -> bundle.putInt(
                entry.key,
                entry.value.trim().toIntOrNull()
                    ?: throw IllegalArgumentException("Invalid integer for ${entry.key}: ${entry.value}")
            )
            ConfigValueType.LONG -> bundle.putLong(
                entry.key,
                entry.value.trim().toLongOrNull()
                    ?: throw IllegalArgumentException("Invalid long for ${entry.key}: ${entry.value}")
            )
            ConfigValueType.DOUBLE -> bundle.putDouble(
                entry.key,
                entry.value.trim().toDoubleOrNull()
                    ?: throw IllegalArgumentException("Invalid double for ${entry.key}: ${entry.value}")
            )
            ConfigValueType.STRING_ARRAY -> bundle.putStringArray(entry.key, parseStringArray(entry.value))
            ConfigValueType.INT_ARRAY -> bundle.putIntArray(entry.key, parseIntArray(entry.value))
            ConfigValueType.LONG_ARRAY -> bundle.putLongArray(entry.key, parseLongArray(entry.value))
            ConfigValueType.DOUBLE_ARRAY -> bundle.putDoubleArray(entry.key, parseDoubleArray(entry.value))
            ConfigValueType.PERSISTABLE_BUNDLE -> {
                val nested = runCatching { JSONArray(entry.value) }.getOrElse {
                    throw IllegalArgumentException("Invalid nested bundle for ${entry.key}: ${it.message}")
                }
                bundle.putPersistableBundle(entry.key, jsonToBundle(nested))
            }
            ConfigValueType.UNSUPPORTED ->
                throw IllegalArgumentException("Unsupported config type for ${entry.key}: ${entry.value}")
        }
    }

    /**
     * JVM 可测试的等价转换：保持与 putEntryIntoBundle 相同的数据类型语义。
     */
    internal fun putEntryIntoMap(target: MutableMap<String, Any?>, entry: ConfigEntry) {
        when (entry.type) {
            ConfigValueType.STRING -> target[entry.key] = entry.value
            ConfigValueType.BOOLEAN -> target[entry.key] =
                entry.value.trim().equals("true", ignoreCase = true) || entry.value.trim() == "1"
            ConfigValueType.INT -> target[entry.key] = entry.value.trim().toIntOrNull()
                ?: throw IllegalArgumentException("Invalid integer for ${entry.key}: ${entry.value}")
            ConfigValueType.LONG -> target[entry.key] = entry.value.trim().toLongOrNull()
                ?: throw IllegalArgumentException("Invalid long for ${entry.key}: ${entry.value}")
            ConfigValueType.DOUBLE -> target[entry.key] = entry.value.trim().toDoubleOrNull()
                ?: throw IllegalArgumentException("Invalid double for ${entry.key}: ${entry.value}")
            ConfigValueType.STRING_ARRAY -> target[entry.key] = parseStringArray(entry.value)
            ConfigValueType.INT_ARRAY -> target[entry.key] = parseIntArray(entry.value)
            ConfigValueType.LONG_ARRAY -> target[entry.key] = parseLongArray(entry.value)
            ConfigValueType.DOUBLE_ARRAY -> target[entry.key] = parseDoubleArray(entry.value)
            ConfigValueType.PERSISTABLE_BUNDLE -> target[entry.key] =
                runCatching { jsonToEntries(JSONArray(entry.value)) }.getOrElse {
                    throw IllegalArgumentException("Invalid nested bundle for ${entry.key}: ${it.message}")
                }
            ConfigValueType.UNSUPPORTED ->
                throw IllegalArgumentException("Unsupported config type for ${entry.key}: ${entry.value}")
        }
    }

    internal fun classpathFor(sourceDir: String, splitSourceDirs: Array<out String>?): String {
        val parts = linkedSetOf<String>()
        if (sourceDir.isNotBlank()) parts.add(sourceDir)
        splitSourceDirs?.forEach { if (it.isNotBlank()) parts.add(it) }
        return parts.joinToString(":")
    }

    /** App 进程侧调用 su 运行本 CLI。 */
    internal fun execute(
        apkPath: String,
        splitSourceDirs: Array<out String>?,
        vararg cliArgs: String
    ): JSONObject {
        val classpath = classpathFor(apkPath, splitSourceDirs)
        val escapedClasspath = classpath.replace("'", "'\\''")
        val escapedArgs = cliArgs.joinToString(" ") { arg ->
            "'" + arg.replace("'", "'\\''") + "'"
        }
        val cmd = "CLASSPATH='$escapedClasspath' app_process -Djava.class.path='$escapedClasspath' / ${RootCarrierConfigCli::class.java.name} $escapedArgs"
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

    internal fun execute(apkPath: String, vararg cliArgs: String): JSONObject =
        execute(apkPath, null, *cliArgs)
}
