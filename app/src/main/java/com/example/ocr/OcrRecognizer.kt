package com.example.ocr

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

sealed class OcrResult {
    data class Success(val text: String) : OcrResult()
    data object Empty : OcrResult()
    data class Error(val message: String?) : OcrResult()
}

/**
 * Menjalankan ML Kit Text Recognition offline (model tertanam) di memori.
 * Tidak pernah menyimpan gambar ke Galeri, memperbesar 2x khusus potongan kecil,
 * menyusun ulang hasil dengan bounding box kata, dan langsung membebaskan bitmap.
 */
object OcrRecognizer {

    private const val SMALL_CROP_WIDTH_THRESHOLD = 800
    private const val SMALL_CROP_HEIGHT_THRESHOLD = 220
    private const val MAX_UPSCALED_DIMENSION = 3200
    private const val MAX_UPSCALED_PIXELS = 6_000_000L

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val chineseRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognizeFromCrop(
        sourceBitmap: Bitmap,
        cropRect: Rect,
    ): OcrResult = withContext(Dispatchers.Default) {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return@withContext OcrResult.Error("Bitmap sumber tidak tersedia.")
        }

        val safeLeft = cropRect.left.coerceIn(0, sourceBitmap.width - 1)
        val safeTop = cropRect.top.coerceIn(0, sourceBitmap.height - 1)
        val safeWidth = (cropRect.right - safeLeft).coerceIn(1, sourceBitmap.width - safeLeft)
        val safeHeight = (cropRect.bottom - safeTop).coerceIn(1, sourceBitmap.height - safeTop)

        var croppedBitmap: Bitmap? = null
        var upscaledBitmap: Bitmap? = null

        try {
            croppedBitmap = Bitmap.createBitmap(
                sourceBitmap,
                safeLeft,
                safeTop,
                safeWidth,
                safeHeight,
            )

            val ocrInputBitmap = if (shouldUpscale2x(safeWidth, safeHeight)) {
                val targetW = safeWidth * 2
                val targetH = safeHeight * 2
                upscaledBitmap = Bitmap.createScaledBitmap(croppedBitmap, targetW, targetH, true)
                upscaledBitmap
            } else {
                croppedBitmap
            }

            val inputImage = InputImage.fromBitmap(ocrInputBitmap, 0)
            // Pakai model Chinese jika hasil mengandung huruf Han; selain itu pakai model Latin
            val chineseResult = awaitTextRecognition(chineseRecognizer, inputImage)
            val chosenVisionText = if (OcrTextLayoutBuilder.containsHan(chineseResult.text)) {
                chineseResult
            } else {
                awaitTextRecognition(latinRecognizer, inputImage)
            }

            val words = extractWordBoxes(chosenVisionText)
            val reconstructed = OcrTextLayoutBuilder.reconstruct(words)

            if (reconstructed.isBlank()) {
                OcrResult.Empty
            } else {
                OcrResult.Success(reconstructed)
            }
        } catch (t: Throwable) {
            OcrResult.Error(t.message)
        } finally {
            // Pastikan semua bitmap sementara segera dibebaskan dari memori
            if (upscaledBitmap != null && upscaledBitmap !== croppedBitmap && !upscaledBitmap.isRecycled) {
                upscaledBitmap.recycle()
            }
            if (croppedBitmap != null && croppedBitmap !== sourceBitmap && !croppedBitmap.isRecycled) {
                croppedBitmap.recycle()
            }
        }
    }

    private fun shouldUpscale2x(width: Int, height: Int): Boolean {
        val isSmall = width < SMALL_CROP_WIDTH_THRESHOLD || height < SMALL_CROP_HEIGHT_THRESHOLD
        if (!isSmall) return false

        val nextW = width * 2
        val nextH = height * 2
        return nextW <= MAX_UPSCALED_DIMENSION &&
            nextH <= MAX_UPSCALED_DIMENSION &&
            nextW.toLong() * nextH.toLong() <= MAX_UPSCALED_PIXELS
    }

    private fun extractWordBoxes(visionText: Text): List<OcrWordBox> {
        val words = mutableListOf<OcrWordBox>()
        for (block in visionText.textBlocks) {
            for (line in block.lines) {
                if (line.elements.isNotEmpty()) {
                    for (element in line.elements) {
                        val box = element.boundingBox ?: continue
                        words.add(
                            OcrWordBox(
                                text = element.text,
                                left = box.left,
                                top = box.top,
                                right = box.right,
                                bottom = box.bottom,
                            ),
                        )
                    }
                } else {
                    val box = line.boundingBox ?: continue
                    if (line.text.isNotBlank()) {
                        words.add(
                            OcrWordBox(
                                text = line.text,
                                left = box.left,
                                top = box.top,
                                right = box.right,
                                bottom = box.bottom,
                            ),
                        )
                    }
                }
            }
        }
        return words
    }

    private suspend fun awaitTextRecognition(
        recognizer: TextRecognizer,
        image: InputImage,
    ): Text =
        suspendCancellableCoroutine { continuation ->
            recognizer.process(image)
                .addOnSuccessListener { result ->
                    if (continuation.isActive) {
                        continuation.resume(result)
                    }
                }
                .addOnFailureListener { error ->
                    if (continuation.isActive) {
                        continuation.resumeWith(Result.failure(error))
                    }
                }
                .addOnCanceledListener {
                    if (continuation.isActive) {
                        continuation.cancel()
                    }
                }
        }
}
