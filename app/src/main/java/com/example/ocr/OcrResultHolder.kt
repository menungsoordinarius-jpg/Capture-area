package com.example.ocr

import java.util.concurrent.atomic.AtomicReference

/**
 * Penampung satu-kali-pakai di memori untuk mencegah TransactionTooLargeException
 * saat mengirim teks OCR panjang ke OcrResultActivity.
 */
object OcrResultHolder {
    private val pendingResult = AtomicReference<OcrResult?>(null)

    fun put(result: OcrResult) {
        pendingResult.set(result)
    }

    fun consume(): OcrResult? = pendingResult.getAndSet(null)
}
