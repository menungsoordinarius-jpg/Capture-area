package com.example.translate

import android.content.Context
import com.example.ocr.OcrImageMode
import com.example.ocr.OcrSourceScript
import com.google.mlkit.nl.translate.TranslateLanguage

enum class TranslationEngineMode(val storageKey: String) {
    OFFLINE("offline"),
    ONLINE("online"),
    ;

    companion object {
        fun fromStorageKey(key: String?): TranslationEngineMode {
            return entries.firstOrNull { it.storageKey == key } ?: OFFLINE
        }
    }
}

/**
 * Menyimpan pilihan terakhir bahasa sumber, tujuan, mode gambar OCR, huruf sumber OCR,
 * serta pengaturan mesin terjemahan (Offline ML Kit / Online Gemini).
 * API key Gemini disimpan terenkripsi lewat [SecureCredentialStore].
 */
class TranslationPreferences(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    )

    fun getSourceLanguage(): String {
        return prefs.getString(KEY_SOURCE_LANG, TranslationLanguageCatalog.AUTO_DETECT_CODE)
            ?: TranslationLanguageCatalog.AUTO_DETECT_CODE
    }

    fun getTargetLanguage(): String {
        val saved = prefs.getString(KEY_TARGET_LANG, TranslateLanguage.INDONESIAN)
            ?: TranslateLanguage.INDONESIAN
        val valid = TranslationLanguageCatalog.isTranslateSupported(saved) ||
            TranslationLanguageCatalog.isOnlineSupported(saved)
        return if (valid) saved else TranslateLanguage.INDONESIAN
    }

    fun setSourceLanguage(code: String) {
        prefs.edit().putString(KEY_SOURCE_LANG, code).apply()
    }

    fun setTargetLanguage(code: String) {
        prefs.edit().putString(KEY_TARGET_LANG, code).apply()
    }

    fun getImageMode(): OcrImageMode {
        val saved = prefs.getString(KEY_IMAGE_MODE, OcrImageMode.NORMAL.storageKey)
        return OcrImageMode.fromStorageKey(saved)
    }

    fun setImageMode(mode: OcrImageMode) {
        prefs.edit().putString(KEY_IMAGE_MODE, mode.storageKey).apply()
    }

    fun getOcrSourceScript(): OcrSourceScript {
        val saved = prefs.getString(KEY_OCR_SCRIPT, OcrSourceScript.AUTO.storageKey)
        return OcrSourceScript.fromStorageKey(saved)
    }

    fun setOcrSourceScript(script: OcrSourceScript) {
        prefs.edit().putString(KEY_OCR_SCRIPT, script.storageKey).apply()
    }

    fun getTranslationEngineMode(): TranslationEngineMode {
        val saved = prefs.getString(KEY_ENGINE_MODE, TranslationEngineMode.OFFLINE.storageKey)
        return TranslationEngineMode.fromStorageKey(saved)
    }

    fun setTranslationEngineMode(mode: TranslationEngineMode) {
        prefs.edit().putString(KEY_ENGINE_MODE, mode.storageKey).apply()
    }

    fun getGeminiModel(): String {
        val saved = prefs.getString(KEY_GEMINI_MODEL, DEFAULT_GEMINI_MODEL)?.trim()
        return if (saved.isNullOrEmpty()) DEFAULT_GEMINI_MODEL else saved
    }

    fun setGeminiModel(model: String) {
        val normalized = model.trim().ifEmpty { DEFAULT_GEMINI_MODEL }
        prefs.edit().putString(KEY_GEMINI_MODEL, normalized).apply()
    }

    fun getGeminiApiKey(): String = SecureCredentialStore.getGeminiApiKey(appContext)

    fun setGeminiApiKey(apiKey: String) {
        SecureCredentialStore.saveGeminiApiKey(appContext, apiKey)
    }

    companion object {
        const val DEFAULT_GEMINI_MODEL = "gemini-3.5-flash-lite"

        private const val PREFS_NAME = "tangkap_area_translate_prefs"
        private const val KEY_SOURCE_LANG = "source_language"
        private const val KEY_TARGET_LANG = "target_language"
        private const val KEY_IMAGE_MODE = "ocr_image_mode"
        private const val KEY_OCR_SCRIPT = "ocr_source_script"
        private const val KEY_ENGINE_MODE = "translation_engine_mode"
        private const val KEY_GEMINI_MODEL = "gemini_model_name"
    }
}
