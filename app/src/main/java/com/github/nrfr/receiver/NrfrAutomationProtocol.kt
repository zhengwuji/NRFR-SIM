package com.github.nrfr.receiver

import java.util.Locale

/**
 * 与桌面端 nrfr-client 对齐的纯 JVM 广播/Deep Link 协议解析与结果码定义。
 * 该文件不依赖 Android API，便于在 app/src/test 中直接做单元测试。
 */
object NrfrAutomationProtocol {
    const val ACTION_AUTOMATION = "com.github.nrfr.action.AUTOMATION"
    const val ACTION_APPLY_PROFILE = "com.github.nrfr.action.APPLY_PROFILE"
    const val ACTION_SET_COUNTRY = "com.github.nrfr.action.SET_COUNTRY"
    const val ACTION_RESET = "com.github.nrfr.action.RESET"
    const val ACTION_APPLY_COUNTRY = "com.github.nrfr.action.APPLY_COUNTRY"
    const val ACTION_IMPORT_PROFILES = "com.github.nrfr.action.IMPORT_PROFILES"
    const val ACTION_EXPORT_PROFILES = "com.github.nrfr.action.EXPORT_PROFILES"
    const val ACTION_RESULT = "com.github.nrfr.action.AUTOMATION_RESULT"

    val ACCEPTED_ACTIONS: Set<String> = setOf(
        ACTION_AUTOMATION,
        ACTION_APPLY_PROFILE,
        ACTION_SET_COUNTRY,
        ACTION_RESET,
        ACTION_APPLY_COUNTRY,
        ACTION_IMPORT_PROFILES,
        ACTION_EXPORT_PROFILES
    )

    const val EXTRA_COMMAND = "command"
    const val EXTRA_PROFILE = "profile"
    const val EXTRA_COUNTRY = "country"
    const val EXTRA_CARRIER = "carrier"
    const val EXTRA_SIM = "sim"
    const val EXTRA_TOKEN = "token"
    const val EXTRA_PATH = "path"
    const val EXTRA_RESTORE = "restore"
    const val EXTRA_CODE = "code"
    const val EXTRA_SUCCESS = "success"
    const val EXTRA_MESSAGE = "message"

    const val RESULT_OK = 1
    const val RESULT_BAD_PARAMS = 2
    const val RESULT_FAILED = 3
    const val RESULT_DISABLED = 4

    /**
     * ADB / 桌面端可访问的目录。应用私有目录会在运行时追加。
     * 注意：这里只做词法白名单校验，实际文件操作前还会做 canonical path 校验。
     */
    val DEFAULT_ALLOWED_PATH_ROOTS: List<String> = listOf(
        "/data/local/tmp",
        "/sdcard",
        "/storage/emulated/0",
        "/storage/self/primary"
    )

    data class Command(
        val type: String,
        val profile: String? = null,
        val country: String? = null,
        val carrier: String? = null,
        val sim: String? = null,
        val token: String? = null,
        val path: String? = null,
        val restore: Boolean = false
    )

    data class Result(
        val code: Int,
        val message: String
    ) {
        val success: Boolean
            get() = code == RESULT_OK

        companion object {
            fun ok(message: String): Result = Result(RESULT_OK, message)
            fun badParams(message: String): Result = Result(RESULT_BAD_PARAMS, message)
            fun failed(message: String): Result = Result(RESULT_FAILED, message)
            fun disabled(message: String): Result = Result(RESULT_DISABLED, message)
        }
    }

    data class ParseOutcome(
        val command: Command?,
        val error: Result? = null
    )

    fun parse(action: String?, extras: Map<String, Any?>): ParseOutcome {
        if (action == null || action !in ACCEPTED_ACTIONS) {
            return ParseOutcome(null, Result.badParams("unsupported action: ${action ?: "null"}"))
        }
        val restore = boolExtra(extras, EXTRA_RESTORE)
        val rawCommand = when (action) {
            ACTION_APPLY_PROFILE -> "apply_profile"
            ACTION_SET_COUNTRY -> "set_country"
            ACTION_RESET -> "reset"
            ACTION_APPLY_COUNTRY -> if (restore) "reset" else "set_country"
            ACTION_IMPORT_PROFILES -> "import_profiles"
            ACTION_EXPORT_PROFILES -> "export_profiles"
            ACTION_AUTOMATION -> stringExtra(extras, EXTRA_COMMAND)
            else -> null
        }?.trim()?.lowercase(Locale.US).orEmpty()

        if (rawCommand.isEmpty()) {
            return ParseOutcome(null, Result.badParams("missing command"))
        }
        val type = when (rawCommand) {
            "apply", "apply_profile" -> "apply_profile"
            "set_country", "set-country" -> "set_country"
            "apply_country", "apply-country" -> if (restore) "reset" else "set_country"
            "reset", "restore" -> "reset"
            "import", "import_profiles", "import-profiles" -> "import_profiles"
            "export", "export_profiles", "export-profiles" -> "export_profiles"
            else -> return ParseOutcome(null, Result.badParams("unsupported command: $rawCommand"))
        }

        val profile = stringExtra(extras, EXTRA_PROFILE)?.takeIf { it.isNotBlank() }
            ?: stringExtra(extras, "profile_id")?.takeIf { it.isNotBlank() }
            ?: stringExtra(extras, "profile_name")?.takeIf { it.isNotBlank() }
        val path = stringExtra(extras, EXTRA_PATH)?.takeIf { it.isNotBlank() }
            ?: stringExtra(extras, "file")?.takeIf { it.isNotBlank() }

        return ParseOutcome(
            Command(
                type = type,
                profile = profile,
                country = stringExtra(extras, EXTRA_COUNTRY),
                carrier = stringExtra(extras, EXTRA_CARRIER),
                sim = stringExtra(extras, EXTRA_SIM),
                token = stringExtra(extras, EXTRA_TOKEN),
                path = path?.trim(),
                restore = restore
            )
        )
    }

    /**
     * 参数级校验。返回 null 表示参数合法；否则返回对应结果码。
     * 无效国家码/缺少路径属于 BAD_PARAMS(2)；非法路径（穿越/不在白名单）属于 FAILED(3)。
     */
    fun validate(command: Command): Result? {
        return when (command.type) {
            "set_country" -> {
                val normalized = normalizeCountry(command.country)
                if (!isValidIsoCountryCode(normalized)) {
                    Result.badParams("invalid country code: $normalized")
                } else {
                    null
                }
            }
            "import_profiles", "export_profiles" -> {
                val path = command.path?.trim().orEmpty()
                when {
                    path.isEmpty() -> Result.badParams("missing path")
                    !isAllowedAutomationPath(path) ->
                        Result.failed("invalid path (absolute allowed root required, traversal rejected): $path")
                    else -> null
                }
            }
            else -> null
        }
    }

    fun normalizeCountry(country: String?): String =
        country?.trim()?.uppercase(Locale.US).orEmpty()

    fun isValidIsoCountryCode(code: String?): Boolean {
        val value = code ?: return false
        return value.length == 2 && value.all { it in 'A'..'Z' || it in 'a'..'z' }
    }

    fun isAllowedAutomationPath(
        path: String,
        roots: List<String> = DEFAULT_ALLOWED_PATH_ROOTS
    ): Boolean {
        if (path.isBlank() || '\u0000' in path || !path.startsWith("/")) return false
        val matchedRoot = roots
            .map { it.trimEnd('/') }
            .filter { it.isNotEmpty() && it.startsWith("/") }
            .firstOrNull { root -> path == root || path.startsWith("$root/") }
            ?: return false
        val suffix = path.removePrefix(matchedRoot)
        if (!suffix.startsWith("/")) return false
        val relative = suffix.substring(1)
        if (relative.isEmpty()) return false
        return relative.split('/').none { segment ->
            segment.isEmpty() || segment == "." || segment == ".."
        }
    }

    private fun stringExtra(extras: Map<String, Any?>, key: String): String? {
        return when (val value = extras[key]) {
            null -> null
            is String -> value
            else -> value.toString()
        }
    }

    private fun boolExtra(extras: Map<String, Any?>, key: String): Boolean {
        return when (val value = extras[key]) {
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> value.trim().equals("true", ignoreCase = true) || value.trim() == "1"
            else -> false
        }
    }
}
