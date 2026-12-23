package com.example.translate

import android.content.Context
import com.example.ocr.OcrImageMode
import com.google.mlkit.nl.translate.TranslateLanguage

/**
 * Menyimpan pilihan terakhir bahasa sumber, tujuan, dan mode gambar OCR
 * menggunakan SharedPreferences ringan.
 * Default: "Deteksi otomatis" -> "Indonesia", Mode gambar: "Normal".
 */
class TranslationPreferences(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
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
        return if (TranslationLanguageCatalog.isTranslateSupported(saved)) {
            saved
        } else {
            TranslateLanguage.INDONESIAN
        }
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

    companion object {
        private const val PREFS_NAME = "tangkap_area_translate_prefs"
        private const val KEY_SOURCE_LANG = "source_language"
        private const val KEY_TARGET_LANG = "target_language"
        private const val KEY_IMAGE_MODE = "ocr_image_mode"
    }
}
