package com.github.nrfr.manager

import android.annotation.SuppressLint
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
import org.json.JSONObject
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
     * 枚举所有激活的 SIM 卡并采集完整诊断状态（含 ICCID/SPN/GID1/漫游/网络类型、当前覆盖详情等）。
     */
    @SuppressLint("MissingPermission", "HardwareIds")
    fun getSimCards(context: Context): List<SimCardInfo> {
        val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return emptyList()
        val subManager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
        val simCards = mutableListOf<SimCardInfo>()

        val modemCount = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) telephonyManager.activeModemCount else {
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
            val serviceState = runCatching { subTm.serviceState }.getOrNull()
            val networkType = runCatching { subTm.dataNetworkType }.getOrNull() ?: TelephonyManager.NETWORK_TYPE_UNKNOWN
            val iccid = runCatching { subManager?.getActiveSubscriptionInfo(subId)?.iccId }.getOrNull().orEmpty()
            val gid1 = runCatching { subTm.groupIdLevel1 }.getOrNull().orEmpty()
            val spn = runCatching { subTm.simOperatorName }.getOrNull().orEmpty()

            val stored = OverrideStore.loadForCard(context, subId, iccid, slotIndex + 1)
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
                    iccid = iccid,
                    spn = spn,
                    gid1 = gid1,
                    voiceRoaming = serviceState?.roaming == true,
                    dataRoaming = runCatching { subTm.isNetworkRoaming }.getOrDefault(false),
                    networkType = networkType,
                    currentConfig = readResult.summary,
                    enabledFeatureIds = readResult.enabledFeatures,
                    customOverrides = stored?.customEntries ?: emptyList(),
                    persistenceMode = if (readResult.summary.isEmpty()) {
                        PersistenceMode.UNKNOWN
                    } else {
                        stored?.persistenceMode ?: PersistenceMode.UNKNOWN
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
                    appSplitDirs(context),
                    "get",
                    subId.toString(),
                    "com.android.shell"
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

    data class StoredOverrideState(
        val active: Boolean,
        val persistent: Boolean,
        val keys: List<String>,
        val profileId: String?
    )

    fun getStoredOverrides(context: Context, subId: Int): OverrideStore.StoredOverride? =
        OverrideStore.load(context, subId)

    fun getOverrideState(context: Context, subId: Int): StoredOverrideState {
        val stored = OverrideStore.load(context, subId)
        val hasOverride = stored.countryCode.isNotBlank() ||
            stored.carrierName.isNotBlank() ||
            stored.featureIds.isNotEmpty() ||
            stored.customEntries.isNotEmpty()
        return StoredOverrideState(
            active = hasOverride,
            persistent = stored.persistenceMode == PersistenceMode.PERSISTENT,
            keys = stored.customEntries.map { it.key },
            profileId = stored.profileId
        )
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
        stored: OverrideStore.StoredOverride?
    ): ReadConfigResult {
        return try {
            val allEntries = getAllCarrierConfig(context, subId)
            val byKey = allEntries.associateBy { it.key }
            val result = linkedMapOf<String, String>()

            val countryVal = byKey[AndroidCarrierConfigManager.KEY_SIM_COUNTRY_ISO_OVERRIDE_STRING]
                ?.value?.trim().orEmpty()
            if (countryVal.isNotEmpty()) {
                result[SimCardInfo.Key.COUNTRY_CODE] = countryVal.uppercase()
            }

            val carrierOverrideEnabled = byKey[AndroidCarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL]
                ?.value?.equals("true", ignoreCase = true) == true
            if (carrierOverrideEnabled) {
                val carrierVal = byKey[AndroidCarrierConfigManager.KEY_CARRIER_NAME_STRING]?.value.orEmpty()
                if (carrierVal.isNotEmpty()) {
                    result[SimCardInfo.Key.CARRIER_NAME] = carrierVal
                }
            }

            val storedFeatures = stored?.featureIds ?: emptySet()
            val activeFeatures = storedFeatures.filter { featureId ->
                val flag = CarrierFeatureFlags.byId[featureId] ?: return@filter false
                flag.entries.all { expected ->
                    val actual = byKey[expected.key]?.value ?: return@all false
                    actual.equals(expected.value, ignoreCase = true)
                }
            }.toSet()

            if (activeFeatures.isNotEmpty()) {
                result[SimCardInfo.Key.FEATURES] = activeFeatures.joinToString(",")
            }
            if (!stored?.customEntries.isNullOrEmpty()) {
                result[SimCardInfo.Key.CUSTOM_COUNT] = stored!!.customEntries.size.toString()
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

    internal fun getSubIdForSlot(slotIndex: Int): Int? {
        if (slotIndex < 0) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val viaPublic = runCatching { SubscriptionManager.getSubscriptionId(slotIndex) }.getOrNull()
            if (viaPublic != null && viaPublic != SubscriptionManager.INVALID_SUBSCRIPTION_ID) return viaPublic
        }
        return try {
            val method = SubscriptionManager::class.java.getMethod(
                "getSubId",
                Int::class.javaPrimitiveType
            )
            val ids = method.invoke(null, slotIndex) as? IntArray
            ids?.firstOrNull()?.takeIf { it >= 0 && it != SubscriptionManager.INVALID_SUBSCRIPTION_ID }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadConfigViaShizuku(context: Context, subId: Int): PersistableBundle? {
        val loader = carrierConfigLoader()
        val pkg = "com.android.shell"
        val appPkg = context.packageName
        val attempts = mutableListOf<() -> PersistableBundle?>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            attempts += { loader.getConfigForSubIdWithFeature(subId, pkg, null) }
            attempts += { loader.getConfigForSubIdWithFeature(subId, pkg, pkg) }
            attempts += { loader.getConfigForSubIdWithFeature(subId, appPkg, appPkg) }
            attempts += { loader.getConfigForSubIdWithFeature(subId, context.packageName, null) }
        }
        attempts += { loader.getConfigForSubId(subId, appPkg) }
        attempts += { loader.getConfigForSubId(subId, pkg) }
        var last: Throwable? = null
        for (attempt in attempts) {
            try {
                attempt()?.let { return it }
            } catch (t: Throwable) {
                last = t
            }
        }
        if (last != null) throw last
        return null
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

    /** 兼容旧签名的便捷写入方法（默认合并当前卡已有覆盖）。 */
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
     * 应用覆盖配置。mergeExisting=true 时未提供的字段保留原有覆盖；
     * mergeExisting=false 时以本次参数重建覆盖集合（未提供的字段被显式清除）。
     */
    fun applyOverrides(
        context: Context,
        subId: Int,
        countryCode: String? = null,
        carrierName: String? = null,
        featureIds: Set<String>? = null,
        customEntries: List<ConfigEntry>? = null,
        mergeExisting: Boolean = true,
        profileId: String? = null,
        iccid: String? = null,
        slot: Int? = null
    ): WriteResult {
        val cardSlot = slot ?: -1
        val existing = if (mergeExisting) {
            OverrideStore.loadForCard(context, subId, iccid.orEmpty(), cardSlot)
        } else {
            null
        }

        val finalCountry = when {
            countryCode.isNullOrBlank() -> existing?.countryCode ?: ""
            else -> countryCode.trim().uppercase()
        }
        if (finalCountry.isNotEmpty() && !isValidIsoCountryCode(finalCountry)) {
            throw IllegalArgumentException("Invalid 2-letter ASCII country code: $finalCountry")
        }

        val finalCarrier = when {
            carrierName.isNullOrBlank() -> existing?.carrierName ?: ""
            else -> carrierName.trim()
        }
        val finalFeatures = if (mergeExisting) {
            (existing?.featureIds ?: emptySet()) + (featureIds ?: emptySet())
        } else {
            featureIds ?: emptySet()
        }
        val finalCustom = if (mergeExisting) {
            val merged = linkedMapOf<String, ConfigEntry>()
            existing?.customEntries?.forEach { entry ->
                if (entry.key.isNotBlank()) merged[entry.key.trim()] = entry.copy(key = entry.key.trim())
            }
            customEntries?.forEach { entry ->
                if (entry.key.isNotBlank()) merged[entry.key.trim()] = entry.copy(key = entry.key.trim())
            }
            merged.values.toList()
        } else {
            customEntries ?: emptyList()
        }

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
            return resetCarrierConfigWithResult(
                context = context,
                subId = subId,
                iccid = iccid,
                slot = slot
            )
        }

        val writeResult = overrideEntries(context, subId, entries.values.toList())
        val stored = OverrideStore.StoredOverride(
            countryCode = finalCountry,
            carrierName = finalCarrier,
            featureIds = finalFeatures,
            customEntries = finalCustom,
            persistenceMode = if (writeResult.persistent) {
                PersistenceMode.PERSISTENT
            } else {
                PersistenceMode.TEMPORARY
            },
            profileId = profileId,
            mergeExisting = mergeExisting
        )
        if (!iccid.isNullOrBlank() && slot != null) {
            OverrideStore.saveForCard(context, subId, iccid, slot, stored)
        } else {
            OverrideStore.save(context, subId, stored)
        }
        if (!profileId.isNullOrBlank()) {
            if (!iccid.isNullOrBlank() && slot != null) {
                OverrideStore.saveBinding(context, iccid, slot, profileId)
            } else {
                OverrideStore.saveBinding(context, subId, profileId)
            }
        }
        return writeResult
    }

    fun resetCarrierConfig(context: Context, subId: Int): Boolean {
        return resetCarrierConfigWithResult(context, subId).usedPrivilegedRunner
    }

    fun resetCarrierConfigWithResult(
        context: Context,
        subId: Int,
        profileId: String? = null,
        iccid: String? = null,
        slot: Int? = null
    ): WriteResult {
        val result = overrideEntries(context, subId, null)
        if (!iccid.isNullOrBlank() && slot != null) {
            OverrideStore.clearForCard(context, subId, iccid, slot)
        } else {
            OverrideStore.clear(context, subId)
        }
        // 还原后解除自动重放绑定，避免下次开机/换卡把已还原的配置再次应用
        OverrideStore.clearBindingForCard(context, subId, iccid.orEmpty(), slot ?: -1)
        return result
    }

    fun refreshCarrierConfig(context: Context, subId: Int): Boolean {
        PrivilegeBackend.invalidateRootCache()
        return when (PrivilegeBackend.resolveActiveBackend(context)) {
            ActiveBackend.ROOT -> runCatching {
                RootCarrierConfigCli.execute(
                    context.applicationInfo.sourceDir,
                    appSplitDirs(context),
                    "refresh",
                    subId.toString()
                )
                true
            }.getOrDefault(false)
            ActiveBackend.SHIZUKU -> runCatching {
                val loader = carrierConfigLoader()
                // notifyConfigChangedForSubId 未公开在编译期 ICarrierConfigLoader stub 中，按方法名反射调用。
                val method = loader.javaClass.methods.firstOrNull {
                    it.name == "notifyConfigChangedForSubId" &&
                        it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType))
                } ?: return@runCatching false
                method.invoke(loader, subId)
                true
            }.getOrDefault(false)
            ActiveBackend.NONE -> false
        }
    }

    fun readSimCountryIso(context: Context, subId: Int): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return ""
        return runCatching {
            createTelephonyManagerForSubId(tm, subId).simCountryIso.orEmpty().uppercase()
        }.getOrDefault("")
    }

    /** 保持历史行为：严格两个 ASCII 字母。 */
    fun isValidIsoCountryCode(code: String?): Boolean {
        val value = code ?: return false
        return value.length == 2 && value.all { it in 'A'..'Z' || it in 'a'..'z' }
    }

    private fun appSplitDirs(context: Context): Array<out String>? =
        runCatching { context.applicationInfo.splitSourceDirs }.getOrNull()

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
                        appSplitDirs(context),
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
                        appSplitDirs(context),
                        "override",
                        subId.toString(),
                        b64
                    )
                }
                if (!json.has("persistent")) {
                    throw IllegalStateException("Root carrier config runner returned no persistence status")
                }
                WriteResult(
                    usedPrivilegedRunner = false,
                    persistent = json.getBoolean("persistent"),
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
                    if (isPermissionFailure(e)) {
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
