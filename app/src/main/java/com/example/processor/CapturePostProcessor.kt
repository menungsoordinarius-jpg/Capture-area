package com.example.processor

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri

/**
 * Kontrak hasil pemrosesan area tangkapan layar.
 * Dirancang modular agar aksi lanjutan seperti OCR atau Terjemahan dapat
 * ditambahkan di masa depan tanpa mengubah TileService, AccessibilityService, atau Overlay.
 */
data class CaptureOutput(
    val savedUri: Uri,
    val widthPx: Int,
    val heightPx: Int,
    val displayName: String,
)

/**
 * Antarmuka ekstensi pasca-tangkapan untuk fitur masa depan (OCR, terjemahan, bagikan cepat).
 */
interface CapturePostProcessor {
    /** Identifier unik prosesor (mis. "ocr_mlkit", "translate_text"). */
    val id: String

    /**
     * Memproses salinan bitmap hasil crop sebelum memori dibebaskan.
     * Pemanggil bertanggung jawab mendaur ulang [croppedBitmap] setelah fungsi ini selesai.
     */
    suspend fun process(context: Context, croppedBitmap: Bitmap, output: CaptureOutput?)
}
