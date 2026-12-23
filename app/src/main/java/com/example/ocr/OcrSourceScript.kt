package com.example.ocr

import androidx.annotation.StringRes
import com.example.R

/**
 * Pilihan huruf/aksara sumber untuk OCR.
 * Default: [AUTO] (Latin, Chinese, Jepang, Korea via ML Kit offline).
 * [ARABIC] menggunakan Tesseract4Android dengan data ara.traineddata di assets.
 */
enum class OcrSourceScript(
    val storageKey: String,
    @StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    AUTO(
        storageKey = "auto",
        labelRes = R.string.ocr_script_auto,
        testTagSuffix = "auto",
    ),
    LATIN(
        storageKey = "latin",
        labelRes = R.string.ocr_script_latin,
        testTagSuffix = "latin",
    ),
    CHINESE(
        storageKey = "chinese",
        labelRes = R.string.ocr_script_chinese,
        testTagSuffix = "chinese",
    ),
    JAPANESE(
        storageKey = "japanese",
        labelRes = R.string.ocr_script_japanese,
        testTagSuffix = "japanese",
    ),
    KOREAN(
        storageKey = "korean",
        labelRes = R.string.ocr_script_korean,
        testTagSuffix = "korean",
    ),
    ARABIC(
        storageKey = "arabic",
        labelRes = R.string.ocr_script_arabic,
        testTagSuffix = "arabic",
    ),
    ;

    companion object {
        fun fromStorageKey(key: String?): OcrSourceScript {
            return entries.firstOrNull { it.storageKey == key } ?: AUTO
        }
    }
}
