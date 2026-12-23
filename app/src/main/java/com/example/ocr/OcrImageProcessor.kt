package com.example.ocr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Prapemrosesan bitmap untuk meningkatkan akurasi deteksi subtitle pada OCR:
 * - Normal: tanpa perubahan piksel.
 * - Kontras tinggi: grayscale + peningkatan kontras.
 * - Warna dibalik: inversi warna (teks terang di latar gelap -> teks gelap di latar terang).
 * - Teks putih saja (threshold): menyisakan piksel putih/hampir putih sebagai teks hitam di latar putih.
 * - Faktor perbesaran 2-3x untuk potongan teks kecil.
 */
object OcrImageProcessor {

    private const val VERY_SMALL_WIDTH_THRESHOLD = 420
    private const val VERY_SMALL_HEIGHT_THRESHOLD = 110
    private const val SMALL_WIDTH_THRESHOLD = 800
    private const val SMALL_HEIGHT_THRESHOLD = 220
    private const val MAX_UPSCALED_DIMENSION = 3200
    private const val MAX_UPSCALED_PIXELS = 6_000_000L

    private const val HIGH_CONTRAST_SCALE = 2.2f
    private const val HIGH_CONTRAST_OFFSET = (-0.5f * HIGH_CONTRAST_SCALE + 0.5f) * 255f

    private const val WHITE_LUMA_THRESHOLD = 175
    private const val WHITE_CHROMA_MAX = 58
    private const val WHITE_MIN_CHANNEL_OVERRIDE = 195

    /**
     * Menghitung faktor perbesaran (1x, 2x, atau 3x) untuk teks kecil
     * dengan tetap membatasi dimensi dan jumlah piksel agar aman bagi memori.
     */
    fun computeUpscaleFactor(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) return 1

        val isVerySmall = width < VERY_SMALL_WIDTH_THRESHOLD || height < VERY_SMALL_HEIGHT_THRESHOLD
        val isSmall = width < SMALL_WIDTH_THRESHOLD || height < SMALL_HEIGHT_THRESHOLD

        if (isVerySmall && canUpscale(width, height, 3)) return 3
        if (isSmall && canUpscale(width, height, 2)) return 2
        return 1
    }

    private fun canUpscale(width: Int, height: Int, factor: Int): Boolean {
        val nextW = width.toLong() * factor
        val nextH = height.toLong() * factor
        return nextW <= MAX_UPSCALED_DIMENSION &&
            nextH <= MAX_UPSCALED_DIMENSION &&
            nextW * nextH <= MAX_UPSCALED_PIXELS
    }

    /**
     * Menentukan apakah sebuah piksel RGB tergolong teks putih (termasuk anti-aliasing ringan).
     */
    fun isWhiteTextPixel(r: Int, g: Int, b: Int): Boolean {
        val minC = minOf(r, g, b)
        if (minC >= WHITE_MIN_CHANNEL_OVERRIDE) return true
        val maxC = maxOf(r, g, b)
        val spread = maxC - minC
        val lum = (299 * r + 587 * g + 114 * b) / 1000
        return lum >= WHITE_LUMA_THRESHOLD && spread <= WHITE_CHROMA_MAX
    }

    /**
     * Memproses [source] sesuai [mode].
     * Untuk [OcrImageMode.NORMAL], mengembalikan instance [source] yang sama tanpa alokasi baru.
     */
    fun applyMode(source: Bitmap, mode: OcrImageMode): Bitmap {
        if (mode == OcrImageMode.NORMAL || source.isRecycled) return source
        return when (mode) {
            OcrImageMode.NORMAL -> source
            OcrImageMode.HIGH_CONTRAST -> applyHighContrast(source)
            OcrImageMode.INVERTED -> applyInvert(source)
            OcrImageMode.WHITE_TEXT_ONLY -> applyWhiteTextThreshold(source)
        }
    }

    /**
     * Membuat salinan bitmap pratinjau independen dengan batas dimensi maksimum [maxDimension].
     */
    fun createPreviewCopy(source: Bitmap, maxDimension: Int): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val largestSide = max(source.width, source.height)
        return if (largestSide <= maxDimension) {
            source.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            val scale = maxDimension.toFloat() / largestSide.toFloat()
            val targetW = (source.width * scale).roundToInt().coerceAtLeast(1)
            val targetH = (source.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(source, targetW, targetH, true)
        }
    }

    private fun applyHighContrast(source: Bitmap): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val grayscale = ColorMatrix().apply { setSaturation(0f) }
        val contrast = ColorMatrix(
            floatArrayOf(
                HIGH_CONTRAST_SCALE, 0f, 0f, 0f, HIGH_CONTRAST_OFFSET,
                0f, HIGH_CONTRAST_SCALE, 0f, 0f, HIGH_CONTRAST_OFFSET,
                0f, 0f, HIGH_CONTRAST_SCALE, 0f, HIGH_CONTRAST_OFFSET,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        grayscale.postConcat(contrast)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(grayscale)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    private fun applyInvert(source: Bitmap): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val invertMatrix = ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(invertMatrix)
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    private fun applyWhiteTextThreshold(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val total = width * height
        val pixels = IntArray(total)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        for (i in 0 until total) {
            val pixel = pixels[i]
            val r = (pixel ushr 16) and 0xFF
            val g = (pixel ushr 8) and 0xFF
            val b = pixel and 0xFF
            // Teks putih dijadikan hitam di latar putih agar ML Kit membaca dengan akurat
            pixels[i] = if (isWhiteTextPixel(r, g, b)) Color.BLACK else Color.WHITE
        }

        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        return output
    }
}
