package com.example.translate

import com.google.mlkit.nl.translate.TranslateLanguage

/**
 * Representasi bahasa terjemahan beserta label berbahasa Indonesia.
 */
data class LanguageOption(
    val code: String,
    val labelId: String,
)

/**
 * Daftar bahasa yang didukung oleh ML Kit Translate offline dengan nama berbahasa Indonesia.
 */
object TranslationLanguageCatalog {
    const val AUTO_DETECT_CODE = "auto"

    val targetLanguages: List<LanguageOption> = listOf(
        LanguageOption(TranslateLanguage.INDONESIAN, "Indonesia"),
        LanguageOption(TranslateLanguage.ENGLISH, "Inggris"),
        LanguageOption(TranslateLanguage.CHINESE, "Mandarin (Tionghoa)"),
        LanguageOption(TranslateLanguage.JAPANESE, "Jepang"),
        LanguageOption(TranslateLanguage.KOREAN, "Korea"),
        LanguageOption(TranslateLanguage.MALAY, "Melayu"),
        LanguageOption(TranslateLanguage.ARABIC, "Arab"),
        LanguageOption(TranslateLanguage.THAI, "Thailand"),
        LanguageOption(TranslateLanguage.VIETNAMESE, "Vietnam"),
        LanguageOption(TranslateLanguage.TAGALOG, "Tagalog"),
        LanguageOption(TranslateLanguage.DUTCH, "Belanda"),
        LanguageOption(TranslateLanguage.FRENCH, "Prancis"),
        LanguageOption(TranslateLanguage.GERMAN, "Jerman"),
        LanguageOption(TranslateLanguage.SPANISH, "Spanyol"),
        LanguageOption(TranslateLanguage.PORTUGUESE, "Portugis"),
        LanguageOption(TranslateLanguage.ITALIAN, "Italia"),
        LanguageOption(TranslateLanguage.RUSSIAN, "Rusia"),
        LanguageOption(TranslateLanguage.TURKISH, "Turki"),
        LanguageOption(TranslateLanguage.HINDI, "Hindi"),
        LanguageOption(TranslateLanguage.POLISH, "Polandia"),
        LanguageOption(TranslateLanguage.UKRAINIAN, "Ukraina"),
        LanguageOption(TranslateLanguage.SWEDISH, "Swedia"),
        LanguageOption(TranslateLanguage.DANISH, "Denmark"),
        LanguageOption(TranslateLanguage.NORWEGIAN, "Norwegia"),
        LanguageOption(TranslateLanguage.FINNISH, "Finlandia"),
        LanguageOption(TranslateLanguage.GREEK, "Yunani"),
        LanguageOption(TranslateLanguage.HEBREW, "Ibrani"),
        LanguageOption(TranslateLanguage.PERSIAN, "Persia"),
        LanguageOption(TranslateLanguage.BENGALI, "Bengali"),
        LanguageOption(TranslateLanguage.TAMIL, "Tamil"),
        LanguageOption(TranslateLanguage.URDU, "Urdu"),
        LanguageOption(TranslateLanguage.CZECH, "Ceko"),
        LanguageOption(TranslateLanguage.ROMANIAN, "Rumania"),
        LanguageOption(TranslateLanguage.HUNGARIAN, "Hungaria"),
    )

    val sourceLanguages: List<LanguageOption> =
        listOf(LanguageOption(AUTO_DETECT_CODE, "Deteksi otomatis")) + targetLanguages

    private val extraOnlineLanguages: List<LanguageOption> = listOf(
        LanguageOption("jv", "Jawa"),
        LanguageOption("su", "Sunda"),
        LanguageOption("min", "Minangkabau"),
        LanguageOption("ban", "Bali"),
        LanguageOption("bug", "Bugis"),
        LanguageOption("ace", "Aceh"),
        LanguageOption("bbc", "Batak Toba"),
        LanguageOption("mad", "Madura"),
        LanguageOption("yue", "Kanton"),
        LanguageOption("my", "Myanmar"),
        LanguageOption("km", "Khmer"),
        LanguageOption("lo", "Lao"),
        LanguageOption("ne", "Nepal"),
        LanguageOption("si", "Sinhala"),
        LanguageOption("kk", "Kazakh"),
        LanguageOption("uz", "Uzbek"),
        LanguageOption("mn", "Mongolia"),
        LanguageOption("sw", "Swahili"),
        LanguageOption("af", "Afrikaans"),
        LanguageOption("sr", "Serbia"),
        LanguageOption("hr", "Kroasia"),
        LanguageOption("sk", "Slowakia"),
        LanguageOption("sl", "Slovenia"),
        LanguageOption("bg", "Bulgaria"),
        LanguageOption("lt", "Lituania"),
        LanguageOption("lv", "Latvia"),
        LanguageOption("et", "Estonia"),
        LanguageOption("is", "Islandia"),
        LanguageOption("ml", "Malayalam"),
        LanguageOption("te", "Telugu"),
        LanguageOption("kn", "Kannada"),
        LanguageOption("mr", "Marathi"),
        LanguageOption("gu", "Gujarati"),
        LanguageOption("pa", "Punjabi"),
    )

    val onlineTargetLanguages: List<LanguageOption> =
        listOf(
            LanguageOption(TranslateLanguage.INDONESIAN, "Indonesia"),
            LanguageOption("jv", "Jawa"),
            LanguageOption("su", "Sunda"),
        ) + (targetLanguages.filterNot { it.code == TranslateLanguage.INDONESIAN }) +
            (extraOnlineLanguages.filterNot { it.code == "jv" || it.code == "su" })

    val onlineSourceLanguages: List<LanguageOption> =
        listOf(LanguageOption(AUTO_DETECT_CODE, "Deteksi otomatis")) + onlineTargetLanguages

    private val labelByCode: Map<String, String> =
        (sourceLanguages + onlineSourceLanguages).associate { it.code to it.labelId }

    private val onlineCodes: Set<String> = onlineTargetLanguages.map { it.code }.toSet()

    fun sourceLanguagesFor(mode: TranslationEngineMode): List<LanguageOption> =
        if (mode == TranslationEngineMode.ONLINE) onlineSourceLanguages else sourceLanguages

    fun targetLanguagesFor(mode: TranslationEngineMode): List<LanguageOption> =
        if (mode == TranslationEngineMode.ONLINE) onlineTargetLanguages else targetLanguages

    fun labelFor(code: String): String {
        val normalized = normalizeDetectedCode(code)
        return labelByCode[normalized] ?: code.uppercase()
    }

    /**
     * Menormalkan kode BCP-47 hasil Language ID (mis. "zh-Latn", "zh-Hans", "en-US", "id-ID")
     * menjadi kode bahasa dasar ML Kit Translate.
     */
    fun normalizeDetectedCode(rawTag: String): String {
        val trimmed = rawTag.trim().lowercase()
        if (trimmed.isEmpty() || trimmed == "und") return ""
        val base = trimmed.substringBefore('-').substringBefore('_')
        return when (base) {
            "in" -> TranslateLanguage.INDONESIAN
            "fil" -> TranslateLanguage.TAGALOG
            "iw" -> TranslateLanguage.HEBREW
            else -> base
        }
    }

    fun isTranslateSupported(code: String): Boolean {
        return TranslateLanguage.fromLanguageTag(code) != null
    }

    fun isOnlineSupported(code: String): Boolean {
        return onlineCodes.contains(normalizeDetectedCode(code))
    }
}
