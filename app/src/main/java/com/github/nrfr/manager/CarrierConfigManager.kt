package com.github.nrfr.manager

import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.os.ServiceManager
import android.telephony.CarrierConfigManager as AndroidCarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyFrameworkInitializer
import android.telephony.TelephonyManager
import android.util.Base64
import com.android.internal.telephony.ICarrierConfigLoader
import com.github.nrfr.data.CarrierFeatureFlags
import com.github.nrfr.data.OverrideStore
import com.github.nrfr.model.ConfigEntry
import com.github.nrfr.model.ConfigValueType
import com.github.nrfr.model.PersistenceMode
import com.github.nrfr.model.SimCardInfo
import com.github.nrfr.model.WriteResult
import org.json.JSONArray
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.ShizukuBinderWrapper
import java.nio.charset.StandardCharsets

object CarrierConfigManager {

    init {
        runCatching {
            HiddenApiBypass.addHiddenApiExemptions("L")
            HiddenApiBypass.addHiddenApiExemptions("I")
        }
    }

    /**
     * 枚举所有激活的 SIM 卡并采集完整诊断状态（含 simCountryIso、networkCountryIso、MCC/MNC、
     * 当前覆盖详情、进阶开关状态、自定义覆盖项与持久化状态）。
     */
    fun getSimCards(context: Context): List<SimCardInfo> {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return emptyList()
        val simCards = mutableListOf<SimCardInfo>()

        val modemCount = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                telephonyManager.activeModemCount
            } else {
                @Suppress("DEPRECATION")
                telephonyManager.phoneCount
            }
        } catch (_: Exception) {
            2
        }.coerceAtLeast(1)

        for (slotIndex in 0 until modemCount) {
            val subId = getSubIdForSlot(slotIndex) ?: continue
            val subTm = createTelephonyManagerForSubId(telephonyManager, subId)
            val networkOpName = runCatching { subTm.networkOperatorName.orEmpty() }.getOrDefault("")
            val simOpName = runCatching { subTm.simOperatorName.orEmpty() }.getOrDefault("")
            val simCountryIso = runCatching { subTm.simCountryIso.orEmpty().uppercase() }.getOrDefault("")
            val networkCountryIso = runCatching { subTm.networkCountryIso.orEmpty().uppercase() }.getOrDefault("")
            val simOperator = runCatching { subTm.simOperator.orEmpty() }.getOrDefault("")

            val stored = OverrideStore.load(context, subId)
            val readResult = readCurrentConfig(context, subId, stored)

            simCards.add(
                SimCardInfo(
                    slot = slotIndex + 1,
                    subId = subId,
                    carrierName = networkOpName.ifBlank { simOpName },
                    simCountryIso = simCountryIso,
                    networkCountryIso = networkCountryIso,
                    simOperator = simOperator,
                    simOperatorName = simOpName,
                    currentConfig = readResult.summary,
                    enabledFeatureIds = readResult.enabledFeatures,
                    customOverrides = stored.customEntries,
                    persistenceMode = if (readResult.summary.isEmpty()) {
                        PersistenceMode.UNKNOWN
                    } else {
                        stored.persistenceMode
                    },
                    hasError = readResult.hasError,
                    errorMessage = readResult.errorMessage
                )
            )
        }
        return simCards
    }

    /**
     * 读取指定 SIM 卡当前生效的全部系统 CarrierConfig 键值（用于专家模式查看器）。
     */
    fun getAllCarrierConfig(context: Context, subId: Int): List<ConfigEntry> {
        val backend = PrivilegeBackend.resolveActiveBackend(context)
        return when (backend) {
            ActiveBackend.ROOT -> {
                val res = RootCarrierConfigCli.execute(
                    context.applicationInfo.sourceDir,
                    "get",
                    subId.toString(),
                    context.packageName
                )
                val arr = res.optJSONArray("entries") ?: JSONArray()
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { ConfigEntry.fromJson(it) }?.let { add(it) }
                    }
                }
            }
            ActiveBackend.SHIZUKU -> {
                val bundle = loadConfigViaShizuku(context, subId)
                val arr = RootCarrierConfigCli.bundleToJsonArray(bundle)
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { ConfigEntry.fromJson(it) }?.let { add(it) }
                    }
                }
            }
            ActiveBackend.NONE -> throw IllegalStateException("No active privilege backend (Shizuku or Root)")
        }
    }

    private data class ReadConfigResult(
        val summary: Map<String, String>,
        val enabledFeatures: Set<String>,
        val hasError: Boolean,
        val errorMessage: String?
    )

    private fun readCurrentConfig(
        context: Context,
        subId: Int,
        stored: OverrideStore.StoredOverride
    ): ReadConfigResult {
        return try {
            val allEntries = getAllCarrierConfig(context, subId)
            val byKey = allEntries.associateBy { it.key }
            val result = linkedMapOf<String, String>()

            val countryVal = byKey[AndroidCarrierConfigManager.KEY_SIM_COUNTRY_ISO_OVERRIDE_STRING]
                ?.value
                ?.trim()
                .orEmpty()
            if (countryVal.isNotEmpty()) {
                result[SimCardInfo.Key.COUNTRY_CODE] = countryVal.uppercase()
            }

            val carrierOverrideEnabled = byKey[AndroidCarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL]
                ?.value
                ?.equals("true", ignoreCase = true) == true
            if (carrierOverrideEnabled) {
                val carrierVal = byKey[AndroidCarrierConfigManager.KEY_CARRIER_NAME_STRING]
                    ?.value
                    .orEmpty()
                if (carrierVal.isNotEmpty()) {
                    result[SimCardInfo.Key.CARRIER_NAME] = carrierVal
                }
            }

            // 校验本地记录的高级开关是否仍在系统生效配置中保持启用
            val activeFeatures = stored.featureIds.filter { featureId ->
                val flag = CarrierFeatureFlags.byId[featureId] ?: return@filter false
                flag.entries.all { expected ->
                    val actual = byKey[expected.key]?.value ?: return@all false
                    actual.equals(expected.value, ignoreCase = true)
                }
            }.toSet()

            if (activeFeatures.isNotEmpty()) {
                result[SimCardInfo.Key.FEATURES] = activeFeatures.joinToString(",")
            }
            if (stored.customEntries.isNotEmpty()) {
                result[SimCardInfo.Key.CUSTOM_COUNT] = stored.customEntries.size.toString()
            }

            ReadConfigResult(
                summary = result,
                enabledFeatures = activeFeatures,
                hasError = false,
                errorMessage = null
            )
        } catch (e: Exception) {
            ReadConfigResult(
                summary = emptyMap(),
                enabledFeatures = emptySet(),
                hasError = true,
                errorMessage = e.message ?: e.javaClass.simpleName
            )
        }
    }

    private fun getSubIdForSlot(slotIndex: Int): Int? {
        return try {
            val method = SubscriptionManager::class.java.getMethod(
                "getSubId",
                Int::class.javaPrimitiveType
            )
            val ids = method.invoke(null, slotIndex) as? IntArray
            ids?.firstOrNull()?.takeIf { it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadConfigViaShizuku(context: Context, subId: Int): PersistableBundle? {
        val loader = carrierConfigLoader()
        return try {
            loader.getConfigForSubId(subId, context.packageName)
        } catch (_: Throwable) {
            loader.getConfigForSubIdWithFeature(subId, context.packageName, null)
        }
    }

    private fun carrierConfigLoader(): ICarrierConfigLoader {
        val rawBinder = runCatching {
            TelephonyFrameworkInitializer
                .getTelephonyServiceManager()
                .carrierConfigServiceRegisterer
                .get()
        }.getOrNull() ?: ServiceManager.getService("carrier_config")

        return ICarrierConfigLoader.Stub.asInterface(
            ShizukuBinderWrapper(
                checkNotNull(rawBinder) {
                    "CarrierConfig service binder not available (Shizuku not running?)"
                }
            )
        )
    }

    private fun createTelephonyManagerForSubId(
        telephonyManager: TelephonyManager,
        subId: Int
    ): TelephonyManager {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                telephonyManager.createForSubscriptionId(subId)
            } else {
                TelephonyManager::class.java.getMethod(
                    "createForSubscriptionId",
                    Int::class.javaPrimitiveType
                ).invoke(telephonyManager, subId) as TelephonyManager
            }
        } catch (_: Exception) {
            telephonyManager
        }
    }

    /**
     * 兼容旧签名的便捷写入方法（默认合并当前卡已有覆盖）。
     */
    fun setCarrierConfig(
        context: Context,
        subId: Int,
        countryCode: String?,
        carrierName: String? = null
    ): Boolean {
        val res = applyOverrides(
            context = context,
            subId = subId,
            countryCode = countryCode,
            carrierName = carrierName,
            mergeExisting = true
        )
        return res.usedPrivilegedRunner
    }

    /**
     * 应用覆盖配置：支持国家码、运营商名、高频进阶开关、专家模式自定义键值对。
     * 当 mergeExisting = true 且某项传 null 时，自动保留该卡原有覆盖，不再互相清空。
     */
    fun applyOverrides(
        context: Context,
        subId: Int,
        countryCode: String? = null,
        carrierName: String? = null,
        featureIds: Set<String>? = null,
        customEntries: List<ConfigEntry>? = null,
        mergeExisting: Boolean = true
    ): WriteResult {
        val existing = if (mergeExisting) OverrideStore.load(context, subId) else OverrideStore.StoredOverride()

        val finalCountry = when {
            countryCode == null -> existing.countryCode
            countryCode.isBlank() -> ""
            else -> countryCode.trim().uppercase()
        }
        if (finalCountry.isNotEmpty() && !isValidIsoCountryCode(finalCountry)) {
            throw IllegalArgumentException("Invalid 2-letter ASCII country code: $finalCountry")
        }

        val finalCarrier = when {
            carrierName == null -> existing.carrierName
            else -> carrierName.trim()
        }
        val finalFeatures = featureIds ?: existing.featureIds
        val finalCustom = customEntries ?: existing.customEntries

        val entries = linkedMapOf<String, ConfigEntry>()
        if (finalCountry.length == 2) {
            entries[AndroidCarrierConfigManager.KEY_SIM_COUNTRY_ISO_OVERRIDE_STRING] = ConfigEntry(
                key = AndroidCarrierConfigManager.KEY_SIM_COUNTRY_ISO_OVERRIDE_STRING,
                type = ConfigValueType.STRING,
                value = finalCountry.lowercase()
            )
        }
        if (finalCarrier.isNotEmpty()) {
            entries[AndroidCarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL] = ConfigEntry(
                key = AndroidCarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL,
                type = ConfigValueType.BOOLEAN,
                value = "true"
            )
            entries[AndroidCarrierConfigManager.KEY_CARRIER_NAME_STRING] = ConfigEntry(
                key = AndroidCarrierConfigManager.KEY_CARRIER_NAME_STRING,
                type = ConfigValueType.STRING,
                value = finalCarrier
            )
        }
        for (id in finalFeatures) {
            CarrierFeatureFlags.byId[id]?.entries?.forEach { entry ->
                entries[entry.key] = entry
            }
        }
        for (entry in finalCustom) {
            if (entry.key.isNotBlank()) {
                entries[entry.key.trim()] = entry.copy(key = entry.key.trim())
            }
        }

        if (entries.isEmpty()) {
            return resetCarrierConfigWithResult(context, subId)
        }

        val writeResult = overrideEntries(context, subId, entries.values.toList())
        OverrideStore.save(
            context,
            subId,
            OverrideStore.StoredOverride(
                countryCode = finalCountry,
                carrierName = finalCarrier,
                featureIds = finalFeatures,
                customEntries = finalCustom,
                persistenceMode = if (writeResult.persistent) {
                    PersistenceMode.PERSISTENT
                } else {
                    PersistenceMode.TEMPORARY
                }
            )
        )
        return writeResult
    }

    fun resetCarrierConfig(context: Context, subId: Int): Boolean {
        return resetCarrierConfigWithResult(context, subId).usedPrivilegedRunner
    }

    fun resetCarrierConfigWithResult(context: Context, subId: Int): WriteResult {
        val result = overrideEntries(context, subId, null)
        OverrideStore.clear(context, subId)
        return result
    }

    fun readSimCountryIso(context: Context, subId: Int): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return ""
        return runCatching {
            createTelephonyManagerForSubId(tm, subId).simCountryIso.orEmpty().uppercase()
        }.getOrDefault("")
    }

    fun isValidIsoCountryCode(code: String): Boolean {
        return code.length == 2 && code.all { it in 'A'..'Z' || it in 'a'..'z' }
    }

    private fun overrideEntries(
        context: Context,
        subId: Int,
        entries: List<ConfigEntry>?
    ): WriteResult {
        val backend = PrivilegeBackend.resolveActiveBackend(context)
        return when (backend) {
            ActiveBackend.ROOT -> {
                val json = if (entries == null) {
                    RootCarrierConfigCli.execute(
                        context.applicationInfo.sourceDir,
                        "reset",
                        subId.toString()
                    )
                } else {
                    val arr = JSONArray().apply { entries.forEach { put(it.toJson()) } }
                    val b64 = Base64.encodeToString(
                        arr.toString().toByteArray(StandardCharsets.UTF_8),
                        Base64.NO_WRAP
                    )
                    RootCarrierConfigCli.execute(
                        context.applicationInfo.sourceDir,
                        "override",
                        subId.toString(),
                        b64
                    )
                }
                WriteResult(
                    usedPrivilegedRunner = false,
                    persistent = json.optBoolean("persistent", true),
                    verifiedCountryIso = readSimCountryIso(context, subId)
                )
            }
            ActiveBackend.SHIZUKU -> {
                val bundle = entries?.let { list ->
                    PersistableBundle().also { b ->
                        list.forEach { RootCarrierConfigCli.putEntryIntoBundle(b, it) }
                    }
                }
                try {
                    carrierConfigLoader().overrideConfig(subId, bundle, true)
                    WriteResult(
                        usedPrivilegedRunner = false,
                        persistent = true,
                        verifiedCountryIso = readSimCountryIso(context, subId)
                    )
                } catch (e: SecurityException) {
                    if (e.message?.contains("cannot be invoked by shell") == true ||
                        e.message?.contains("MODIFY_PHONE_STATE") == true
                    ) {
                        val runnerResult = PrivilegedCarrierConfigRunner.overrideConfig(context, subId, bundle)
                        WriteResult(
                            usedPrivilegedRunner = true,
                            persistent = runnerResult.persistent,
                            verifiedCountryIso = readSimCountryIso(context, subId)
                        )
                    } else {
                        throw e
                    }
                }
            }
            ActiveBackend.NONE -> throw IllegalStateException("No active privilege backend (Shizuku or Root)")
        }
    }
}
