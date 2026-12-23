package com.example.ocr

import androidx.annotation.StringRes
import com.example.R

/**
 * Mode prapemrosesan gambar sebelum dikirim ke ML Kit OCR.
 * Default: [NORMAL] (tanpa mengubah piksel asli).
 */
enum class OcrImageMode(
    val storageKey: String,
    @StringRes val labelRes: Int,
    val testTagSuffix: String,
) {
    NORMAL(
        storageKey = "normal",
        labelRes = R.string.ocr_image_mode_normal,
        testTagSuffix = "normal",
    ),
    HIGH_CONTRAST(
        storageKey = "high_contrast",
        labelRes = R.string.ocr_image_mode_high_contrast,
        testTagSuffix = "high_contrast",
    ),
    INVERTED(
        storageKey = "inverted",
        labelRes = R.string.ocr_image_mode_inverted,
        testTagSuffix = "inverted",
    ),
    WHITE_TEXT_ONLY(
        storageKey = "white_text_only",
        labelRes = R.string.ocr_image_mode_white_text,
        testTagSuffix = "white_text_only",
    ),
    ;

    companion object {
        fun fromStorageKey(key: String?): OcrImageMode {
            return entries.firstOrNull { it.storageKey == key } ?: NORMAL
        }
    }
}
