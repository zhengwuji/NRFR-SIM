package com.github.nrfr.data

import java.util.Locale

object CountryPresets {
    data class CountryInfo(
        val code: String,
        val popular: Boolean = false
    ) {
        val flag: String
            get() = countryCodeToFlag(code)

        /** 跟随当前系统语言返回本地化国家/地区名。 */
        fun localizedName(locale: Locale = Locale.getDefault()): String {
            return Locale.Builder().setRegion(code).build().getDisplayCountry(locale).ifBlank { code }
        }

        /** 英文名（用于中英文双语搜索匹配）。 */
        fun englishName(): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH)

        /** 中文名（用于英文界面也能按中文搜索）。 */
        fun chineseName(): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.SIMPLIFIED_CHINESE)

        fun matches(query: String): Boolean {
            val q = query.trim()
            if (q.isEmpty()) return true
            return code.contains(q, ignoreCase = true) ||
                localizedName().contains(q, ignoreCase = true) ||
                englishName().contains(q, ignoreCase = true) ||
                chineseName().contains(q, ignoreCase = true)
        }
    }

    private val popularCodes = listOf(
        "JP", "US", "TW", "HK", "SG", "KR", "GB", "CN", "MO", "CA", "AU", "DE"
    )

    private val otherCodes = listOf(
        "FR", "IT", "ES", "PT", "NL", "CH", "SE", "NO", "PL", "RU", "TR",
        "IN", "NZ", "MY", "TH", "VN", "ID", "PH", "MX", "BR", "AR", "CL",
        "ZA", "AE", "SA", "IL", "EG", "UA", "IE", "AT", "BE", "FI", "DK"
    )

    val countries: List<CountryInfo> by lazy {
        popularCodes.map { CountryInfo(it, popular = true) } +
            otherCodes.map { CountryInfo(it, popular = false) }
    }

    fun findByCode(code: String): CountryInfo? =
        countries.find { it.code.equals(code, ignoreCase = true) }

    fun displayLabel(code: String, locale: Locale = Locale.getDefault()): String {
        val upper = code.uppercase()
        if (upper.length != 2) return upper
        val flag = countryCodeToFlag(upper)
        val name = Locale.Builder().setRegion(upper).build().getDisplayCountry(locale).ifBlank { upper }
        return "$flag $name ($upper)"
    }

    fun countryCodeToFlag(code: String): String {
        val upper = code.uppercase()
        if (upper.length != 2 || !upper.all { it in 'A'..'Z' }) return "🌐"
        val first = Character.codePointAt(upper, 0) - 0x41 + 0x1F1E6
        val second = Character.codePointAt(upper, 1) - 0x41 + 0x1F1E6
        return String(Character.toChars(first)) + String(Character.toChars(second))
    }
}
