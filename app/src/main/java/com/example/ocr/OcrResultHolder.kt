package com.example.ocr

import android.graphics.Bitmap
import java.util.concurrent.atomic.AtomicReference

/**
 * Paket hasil OCR satu-kali-pakai beserta pratinjau hasil proses dan salinan
 * crop mentah terbatas agar pengguna dapat mengganti mode gambar dari jendela hasil.
 */
data class OcrSessionPayload(
    val result: OcrResult,
    val imageMode: OcrImageMode = OcrImageMode.NORMAL,
    val sourceScript: OcrSourceScript = OcrSourceScript.AUTO,
    val rawCropBitmap: Bitmap? = null,
    val processedPreviewBitmap: Bitmap? = null,
    val upscaleFactor: Int = 1,
)

/**
 * Penampung satu-kali-pakai di memori untuk mencegah TransactionTooLargeException
 * saat mengirim teks OCR panjang dan bitmap pratinjau ke OcrResultActivity.
 */
object OcrResultHolder {
    private val pendingPayload = AtomicReference<OcrSessionPayload?>(null)

    fun put(result: OcrResult) {
        putPayload(OcrSessionPayload(result = result))
    }

    fun putPayload(payload: OcrSessionPayload) {
        val previous = pendingPayload.getAndSet(payload)
        if (previous != null) {
            recycleIfUnused(previous.processedPreviewBitmap, payload)
            recycleIfUnused(previous.rawCropBitmap, payload)
        }
    }

    fun consume(): OcrResult? = consumePayload()?.result

    fun consumePayload(): OcrSessionPayload? = pendingPayload.getAndSet(null)

    private fun recycleIfUnused(bitmap: Bitmap?, next: OcrSessionPayload) {
        if (bitmap == null || bitmap.isRecycled) return
        if (bitmap === next.rawCropBitmap || bitmap === next.processedPreviewBitmap) return
        bitmap.recycle()
    }
}
