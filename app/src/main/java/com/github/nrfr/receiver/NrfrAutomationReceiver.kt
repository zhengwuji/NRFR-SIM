package com.github.nrfr.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.github.nrfr.data.AppSettings
import com.github.nrfr.data.ProfileStore
import com.github.nrfr.manager.ActiveBackend
import com.github.nrfr.manager.CarrierConfigManager
import com.github.nrfr.manager.PrivilegeBackend
import com.github.nrfr.model.SimCardInfo
import com.github.nrfr.receiver.NrfrAutomationProtocol.Command
import com.github.nrfr.receiver.NrfrAutomationProtocol.Result
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 外部自动化命令（Tasker / MacroDroid / ADB）。
 * 默认关闭，需在应用设置中开启“允许外部自动化控制”；可额外配置调用 Token。
 *
 * 广播协议与结果码与桌面端 nrfr-client/sim.go 对齐：
 * 1=成功，2=参数错误/未知命令/无效国家码，3=执行失败/后端不可用/文件读写失败/Token 拒绝，4=外部自动化未开启。
 */
object NrfrAutomation {
    const val ACTION_AUTOMATION = NrfrAutomationProtocol.ACTION_AUTOMATION
    const val ACTION_APPLY_PROFILE = NrfrAutomationProtocol.ACTION_APPLY_PROFILE
    const val ACTION_SET_COUNTRY = NrfrAutomationProtocol.ACTION_SET_COUNTRY
    const val ACTION_RESET = NrfrAutomationProtocol.ACTION_RESET
    const val ACTION_APPLY_COUNTRY = NrfrAutomationProtocol.ACTION_APPLY_COUNTRY
    const val ACTION_IMPORT_PROFILES = NrfrAutomationProtocol.ACTION_IMPORT_PROFILES
    const val ACTION_EXPORT_PROFILES = NrfrAutomationProtocol.ACTION_EXPORT_PROFILES
    const val ACTION_RESULT = NrfrAutomationProtocol.ACTION_RESULT

    const val EXTRA_COMMAND = NrfrAutomationProtocol.EXTRA_COMMAND
    const val EXTRA_PROFILE = NrfrAutomationProtocol.EXTRA_PROFILE
    const val EXTRA_COUNTRY = NrfrAutomationProtocol.EXTRA_COUNTRY
    const val EXTRA_CARRIER = NrfrAutomationProtocol.EXTRA_CARRIER
    const val EXTRA_SIM = NrfrAutomationProtocol.EXTRA_SIM
    const val EXTRA_TOKEN = NrfrAutomationProtocol.EXTRA_TOKEN
    const val EXTRA_PATH = NrfrAutomationProtocol.EXTRA_PATH
    const val EXTRA_RESTORE = NrfrAutomationProtocol.EXTRA_RESTORE
    const val EXTRA_CODE = NrfrAutomationProtocol.EXTRA_CODE
    const val EXTRA_SUCCESS = NrfrAutomationProtocol.EXTRA_SUCCESS
    const val EXTRA_MESSAGE = NrfrAutomationProtocol.EXTRA_MESSAGE

    const val RESULT_OK = NrfrAutomationProtocol.RESULT_OK
    const val RESULT_BAD_PARAMS = NrfrAutomationProtocol.RESULT_BAD_PARAMS
    const val RESULT_FAILED = NrfrAutomationProtocol.RESULT_FAILED
    const val RESULT_DISABLED = NrfrAutomationProtocol.RESULT_DISABLED

    const val SCHEME = "nrfr"

    @Suppress("DEPRECATION")
    fun parseIntent(intent: Intent): NrfrAutomationProtocol.ParseOutcome {
        val bundle = intent.extras
        val extras: Map<String, Any?> = if (bundle == null) {
            emptyMap()
        } else {
            bundle.keySet().associateWith { key -> bundle.get(key) }
        }
        return NrfrAutomationProtocol.parse(intent.action, extras)
    }

    fun commandFromIntent(intent: Intent): Command? = parseIntent(intent).command

    fun parseUri(uri: Uri): NrfrAutomationProtocol.ParseOutcome {
        if (!SCHEME.equals(uri.scheme, ignoreCase = true)) {
            return NrfrAutomationProtocol.ParseOutcome(
                null,
                Result.badParams("unsupported deep link scheme: ${uri.scheme ?: "null"}")
            )
        }
        val extras = mutableMapOf<String, Any?>()
        uri.queryParameterNames?.forEach { name ->
            extras[name] = uri.getQueryParameter(name)
        }
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        val action = when (host) {
            "apply" -> {
                val hasProfile = !extras["profile"].asString().isNullOrBlank() ||
                    !extras["profile_id"].asString().isNullOrBlank() ||
                    !extras["name"].asString().isNullOrBlank() ||
                    !extras["profile_name"].asString().isNullOrBlank() ||
                    extras["apply_mode"] != null
                val hasCountry = !extras["country"].asString().isNullOrBlank()
                when {
                    hasProfile -> ACTION_APPLY_PROFILE
                    hasCountry -> ACTION_SET_COUNTRY
                    else -> ACTION_APPLY_PROFILE
                }
            }
            "set_country", "set-country" -> ACTION_SET_COUNTRY
            "apply_country", "apply-country" -> ACTION_APPLY_COUNTRY
            "reset" -> ACTION_RESET
            "import_profiles", "import-profiles" -> ACTION_IMPORT_PROFILES
            "export_profiles", "export-profiles" -> ACTION_EXPORT_PROFILES
            else -> return NrfrAutomationProtocol.ParseOutcome(
                null,
                Result.badParams("unsupported deep link: $uri")
            )
        }
        return NrfrAutomationProtocol.parse(action, extras)
    }

    fun commandFromUri(uri: Uri): Command? = parseUri(uri).command

    suspend fun executeUri(context: Context, uri: Uri): Result {
        val appContext = context.applicationContext
        val outcome = parseUri(uri)
        return executeOutcome(appContext, outcome, "deep_link")
    }

    suspend fun executeIntent(context: Context, intent: Intent): Result {
        val appContext = context.applicationContext
        val outcome = parseIntent(intent)
        return executeOutcome(appContext, outcome, "broadcast")
    }

    internal suspend fun executeOutcome(
        context: Context,
        outcome: NrfrAutomationProtocol.ParseOutcome,
        fallbackType: String
    ): Result {
        val error = outcome.error
        if (error != null) {
            record(context, fallbackType, error)
            return error
        }
        return execute(context, outcome.command)
    }

    suspend fun execute(context: Context, command: Command?): Result = withContext(Dispatchers.IO) {
        if (command == null) {
            val res = Result.badParams("unknown or malformed command")
            record(context, "unknown", res)
            return@withContext res
        }
        if (!AppSettings.isAutomationEnabled(context)) {
            val res = Result.disabled("external automation is disabled")
            record(context, command.type, res)
            return@withContext res
        }
        val expected = AppSettings.getAutomationToken(context)
        if (expected.isNotBlank() && command.token != expected) {
            val res = Result.failed("token rejected")
            record(context, command.type, res)
            return@withContext res
        }
        NrfrAutomationProtocol.validate(command)?.let { res ->
            record(context, command.type, res)
            return@withContext res
        }

        val res = try {
            when (command.type) {
                "apply_profile" -> applyProfile(context, command)
                "set_country" -> setCountry(context, command)
                "reset" -> reset(context, command)
                "import_profiles" -> importProfiles(context, command)
                "export_profiles" -> exportProfiles(context, command)
                else -> Result.badParams("unsupported command: ${command.type}")
            }
        } catch (e: Exception) {
            Result.failed(e.message ?: e.javaClass.simpleName)
        }
        record(context, command.type, res)
        res
    }

    private fun backendUnavailable(context: Context): Result? {
        val backend = PrivilegeBackend.resolveActiveBackend(context)
        return if (backend == ActiveBackend.NONE) {
            Result.failed("privileged backend unavailable")
        } else {
            null
        }
    }

    private fun targetCards(context: Context, sim: String?): List<SimCardInfo> {
        val cards = CarrierConfigManager.getSimCards(context)
        return when (sim?.trim()?.lowercase(Locale.US)) {
            "1", "sim1", "0" -> cards.filter { it.slot == 1 }
            "2", "sim2" -> cards.filter { it.slot == 2 }
            else -> cards
        }
    }

    private fun applyProfile(context: Context, command: Command): Result {
        backendUnavailable(context)?.let { return it }
        val profiles = ProfileStore.loadAll(context)
        if (profiles.isEmpty()) return Result.failed("no saved profiles")
        val selector = command.profile?.trim().orEmpty()
        val profile = when {
            selector.isBlank() -> profiles.find { it.id == ProfileStore.getTileProfileId(context) }
                ?: profiles.first()
            else -> profiles.find { it.id == selector }
                ?: profiles.find { it.name.equals(selector, ignoreCase = true) }
                ?: profiles.find { it.name == selector }
        } ?: return Result.badParams("profile not found: $selector")

        val targets = targetCards(context, command.sim)
        if (targets.isEmpty()) return Result.badParams("no matching SIM card")
        targets.forEach { card ->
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
        }
        return Result.ok("applied profile '${profile.name}' to ${targets.size} SIM(s)")
    }

    private fun setCountry(context: Context, command: Command): Result {
        val country = NrfrAutomationProtocol.normalizeCountry(command.country)
        if (!NrfrAutomationProtocol.isValidIsoCountryCode(country)) {
            return Result.badParams("invalid country code: $country")
        }
        backendUnavailable(context)?.let { return it }
        val targets = targetCards(context, command.sim)
        if (targets.isEmpty()) return Result.badParams("no matching SIM card")
        targets.forEach { card ->
            CarrierConfigManager.applyOverrides(
                context = context,
                subId = card.subId,
                countryCode = country,
                carrierName = command.carrier?.trim().orEmpty(),
                featureIds = emptySet(),
                customEntries = emptyList(),
                mergeExisting = true,
                profileId = null,
                iccid = card.iccid,
                slot = card.slot
            )
        }
        return Result.ok("set country $country on ${targets.size} SIM(s)")
    }

    private fun reset(context: Context, command: Command): Result {
        backendUnavailable(context)?.let { return it }
        val targets = targetCards(context, command.sim)
        if (targets.isEmpty()) return Result.badParams("no matching SIM card")
        targets.forEach { card ->
            CarrierConfigManager.resetCarrierConfigWithResult(
                context = context,
                subId = card.subId,
                iccid = card.iccid,
                slot = card.slot
            )
        }
        return Result.ok("reset ${targets.size} SIM(s)")
    }

    private fun importProfiles(context: Context, command: Command): Result {
        val path = command.path?.trim().orEmpty()
        val file = resolveAutomationFile(path)
            ?: return Result.failed("invalid path: $path")
        if (!file.exists() || !file.isFile) {
            return Result.failed("profile file not found: $path")
        }
        if (!file.canRead()) {
            return Result.failed("profile file is not readable: $path")
        }
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            return Result.failed("failed to read $path: ${e.message ?: e.javaClass.simpleName}")
        }
        val count = try {
            val (imported, _) = ProfileStore.importFromJson(context, text)
            imported
        } catch (e: Exception) {
            return Result.failed("failed to parse profiles: ${e.message ?: e.javaClass.simpleName}")
        }
        return Result.ok("imported $count profile(s) from $path")
    }

    private fun exportProfiles(context: Context, command: Command): Result {
        val path = command.path?.trim().orEmpty()
        val file = resolveAutomationFile(path)
            ?: return Result.failed("invalid path: $path")
        val parent = file.parentFile
            ?: return Result.failed("invalid path (no parent directory): $path")
        if (!parent.exists() || !parent.isDirectory) {
            return Result.failed("parent directory not found: ${parent.absolutePath}")
        }
        if (!parent.canWrite()) {
            return Result.failed("parent directory is not writable: ${parent.absolutePath}")
        }
        if (file.exists() && !file.isFile) {
            return Result.failed("target path is not a regular file: $path")
        }
        val profiles = ProfileStore.loadAll(context)
        val json = ProfileStore.exportToJson(profiles)
        return try {
            file.writeText(json, Charsets.UTF_8)
            Result.ok("exported ${profiles.size} profile(s) to $path")
        } catch (e: Exception) {
            Result.failed("failed to write $path: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * 词法白名单 + canonical path 双重校验，阻止 `..`、非白名单目录与符号链接越界。
     */
    internal fun resolveAutomationFile(path: String): File? {
        if (!NrfrAutomationProtocol.isAllowedAutomationPath(path)) return null
        return try {
            val target = File(path).canonicalFile
            val allowed = NrfrAutomationProtocol.DEFAULT_ALLOWED_PATH_ROOTS.mapNotNull { root ->
                runCatching { File(root).canonicalFile }.getOrNull()
            }.distinctBy { it.absolutePath }
            val targetPath = target.absolutePath
            val inside = allowed.any { root ->
                val rootPath = root.absolutePath
                targetPath == rootPath || targetPath.startsWith(rootPath + File.separator)
            }
            if (!inside || allowed.any { it.absolutePath == targetPath }) null else target
        } catch (_: Exception) {
            null
        }
    }

    private fun Any?.asString(): String? = this as? String

    private fun record(context: Context, type: String, result: Result) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val status = if (result.success) "OK" else "FAIL"
        val line = "$stamp [$status:${result.code}] $type: ${result.message}"
        runCatching { AppSettings.setLastAutomationResult(context, line) }
        Log.i("NrfrAutomation", line.replace('\n', ' '))
    }
}

class NrfrAutomationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        if (intent.action !in NrfrAutomationProtocol.ACCEPTED_ACTIONS) return

        val pending = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            var result = Result.failed("automation execution aborted")
            try {
                result = NrfrAutomation.executeIntent(appContext, intent)
            } catch (t: Throwable) {
                result = Result.failed(t.message ?: t.javaClass.simpleName)
            } finally {
                try {
                    pending.resultCode = result.code
                    pending.resultData = result.message
                } catch (_: Throwable) {
                }
                runCatching {
                    appContext.sendBroadcast(
                        Intent(NrfrAutomation.ACTION_RESULT)
                            .setPackage(appContext.packageName)
                            .putExtra(NrfrAutomation.EXTRA_CODE, result.code)
                            .putExtra(NrfrAutomation.EXTRA_SUCCESS, result.success)
                            .putExtra(NrfrAutomation.EXTRA_MESSAGE, result.message)
                    )
                }
                runCatching { pending.finish() }
            }
        }
    }
}
