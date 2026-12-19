package com.github.nrfr.manager

import android.telephony.TelephonyManager
import com.github.nrfr.model.PersistenceMode
import com.github.nrfr.model.SimCardInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 生成可提交 Issue 的脱敏诊断报告。绝不输出 IMSI 或完整 ICCID。
 */
object DiagnosticReport {
    private val longDigitRun = Regex("\\d{14,}")

    fun maskIccid(iccid: String): String {
        val value = iccid.trim()
        return when {
            value.isEmpty() -> "-"
            value.length <= 4 -> "****"
            else -> "****" + value.takeLast(4)
        }
    }

    fun maskSpn(spn: String): String {
        val value = spn.trim()
        return if (value.isEmpty()) "-" else value
    }

    /**
     * 对自由文本中的 ICCID/IMSI 形态数字（14–22 位连续数字）二次脱敏，
     * 防止异常信息或配置摘要意外带出可识别号码。
     */
    fun redactSensitiveText(text: String, iccid: String = ""): String {
        var result = text
        val normalizedIccid = iccid.trim()
        if (normalizedIccid.length >= 5) {
            result = result.replace(normalizedIccid, maskIccid(normalizedIccid), ignoreCase = true)
        }
        return longDigitRun.replace(result) { match ->
            val digits = match.value
            if (digits.length <= 4) "****" else "****" + digits.takeLast(4)
        }
    }

    @Suppress("DEPRECATION")
    fun networkTypeLabel(type: Int): String = when (type) {
        TelephonyManager.NETWORK_TYPE_GPRS -> "GPRS"
        TelephonyManager.NETWORK_TYPE_EDGE -> "EDGE"
        TelephonyManager.NETWORK_TYPE_UMTS -> "UMTS"
        TelephonyManager.NETWORK_TYPE_CDMA -> "CDMA"
        TelephonyManager.NETWORK_TYPE_EVDO_0 -> "EVDO_0"
        TelephonyManager.NETWORK_TYPE_EVDO_A -> "EVDO_A"
        TelephonyManager.NETWORK_TYPE_1xRTT -> "1xRTT"
        TelephonyManager.NETWORK_TYPE_HSDPA -> "HSDPA"
        TelephonyManager.NETWORK_TYPE_HSUPA -> "HSUPA"
        TelephonyManager.NETWORK_TYPE_HSPA -> "HSPA"
        TelephonyManager.NETWORK_TYPE_IDEN -> "IDEN"
        TelephonyManager.NETWORK_TYPE_EVDO_B -> "EVDO_B"
        TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
        TelephonyManager.NETWORK_TYPE_EHRPD -> "EHRPD"
        TelephonyManager.NETWORK_TYPE_HSPAP -> "HSPAP"
        TelephonyManager.NETWORK_TYPE_GSM -> "GSM"
        TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "TD_SCDMA"
        TelephonyManager.NETWORK_TYPE_IWLAN -> "IWLAN"
        19 -> "LTE_CA"
        20 -> "NR_5G"
        TelephonyManager.NETWORK_TYPE_UNKNOWN -> "UNKNOWN"
        else -> "TYPE_$type"
    }

    fun formatReport(
        cards: List<SimCardInfo>,
        backendLabel: String,
        androidRelease: String,
        sdkInt: Int,
        appVersion: String,
        generatedAtMillis: Long = System.currentTimeMillis()
    ): String {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(generatedAtMillis))
        return buildString {
            appendLine("# Nrfr 脱敏诊断报告")
            appendLine()
            appendLine("- App version: ${appVersion.ifBlank { "unknown" }}")
            appendLine("- Backend: ${backendLabel.ifBlank { "unknown" }}")
            appendLine("- Android: ${androidRelease.ifBlank { "unknown" }} (SDK $sdkInt)")
            appendLine("- Generated at: $time")
            appendLine("- SIM count: ${cards.size}")
            if (cards.isEmpty()) {
                appendLine()
                appendLine("未检测到 SIM 卡。")
            }
            cards.forEach { card ->
                appendLine()
                appendLine("## SIM ${card.slot} (subId ${card.subId})")
                appendLine("- Carrier: ${card.displayCarrier}")
                appendLine("- SIM country ISO: ${card.simCountryIso.ifBlank { "-" }}")
                appendLine("- Network country ISO: ${card.networkCountryIso.ifBlank { "-" }}")
                appendLine("- SIM operator (MCC/MNC): ${card.simOperator.ifBlank { "-" }}")
                appendLine("- SPN: ${maskSpn(card.spn)}")
                appendLine("- GID1: ${card.gid1.ifBlank { "-" }}")
                appendLine("- Voice roaming: ${card.voiceRoaming}")
                appendLine("- Data roaming: ${card.dataRoaming}")
                appendLine("- Network type: ${networkTypeLabel(card.networkType)}")
                appendLine("- ICCID (masked): ${maskIccid(card.iccid)}")
                appendLine("- Persistence: ${persistenceLabel(card.persistenceMode)}")
                appendLine(
                    "- Active override summary: " + if (card.currentConfig.isEmpty()) {
                        "none"
                    } else {
                        redactSensitiveText(
                            card.currentConfig.entries.joinToString("; ") { "${it.key}=${it.value}" },
                            card.iccid
                        )
                    }
                )
                if (card.hasError) {
                    val error = redactSensitiveText(card.errorMessage?.take(200) ?: "unknown", card.iccid)
                    appendLine("- Read error: $error")
                }
            }
            appendLine()
            appendLine("> 报告已剔除 IMSI 与完整 ICCID；如仍有顾虑请人工复核后再提交。")
        }
    }

    private fun persistenceLabel(mode: PersistenceMode): String = when (mode) {
        PersistenceMode.PERSISTENT -> "persistent"
        PersistenceMode.TEMPORARY -> "temporary"
        PersistenceMode.UNKNOWN -> "unknown"
    }
}
