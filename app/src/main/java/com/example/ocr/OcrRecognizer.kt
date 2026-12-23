package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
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

data class OcrProcessingOutput(
    val result: OcrResult,
    val imageMode: OcrImageMode,
    val sourceScript: OcrSourceScript = OcrSourceScript.AUTO,
    val rawCropPreview: Bitmap? = null,
    val processedPreview: Bitmap? = null,
    val upscaleFactor: Int = 1,
)

/**
 * Menjalankan ML Kit Text Recognition offline (Latin, Chinese, Jepang, Korea)
 * dan Tesseract4Android (Arab) di memori.
 * Tidak pernah menyimpan gambar ke Galeri, mendukung prapemrosesan mode gambar,
 * memperbesar 2-3x khusus potongan kecil, menyusun ulang hasil dengan bounding box kata,
 * dan langsung membebaskan bitmap sementara.
 */
object OcrRecognizer {

    private const val MAX_RAW_PREVIEW_DIMENSION = 1600
    private const val MAX_PROCESSED_PREVIEW_DIMENSION = 1280

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val chineseRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val japaneseRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    private val koreanRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    suspend fun recognizeFromCrop(
        sourceBitmap: Bitmap,
        cropRect: Rect,
        imageMode: OcrImageMode = OcrImageMode.NORMAL,
        sourceScript: OcrSourceScript = OcrSourceScript.AUTO,
        context: Context? = null,
    ): OcrResult = withContext(Dispatchers.Default) {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return@withContext OcrResult.Error("Bitmap sumber tidak tersedia.")
        }

        val safeLeft = cropRect.left.coerceIn(0, sourceBitmap.width - 1)
        val safeTop = cropRect.top.coerceIn(0, sourceBitmap.height - 1)
        val safeWidth = (cropRect.right - safeLeft).coerceIn(1, sourceBitmap.width - safeLeft)
        val safeHeight = (cropRect.bottom - safeTop).coerceIn(1, sourceBitmap.height - safeTop)

        var croppedBitmap: Bitmap? = null
        try {
            croppedBitmap = Bitmap.createBitmap(
                sourceBitmap,
                safeLeft,
                safeTop,
                safeWidth,
                safeHeight,
            )
            runOcrOnBitmap(
                baseBitmap = croppedBitmap,
                imageMode = imageMode,
                sourceScript = sourceScript,
                context = context,
                keepRawPreview = false,
                keepProcessedPreview = false,
            ).result
        } catch (t: Throwable) {
            OcrResult.Error(t.message)
        } finally {
            if (croppedBitmap != null && croppedBitmap !== sourceBitmap && !croppedBitmap.isRecycled) {
                croppedBitmap.recycle()
            }
        }
    }

    /**
     * Sama seperti [recognizeFromCrop], namun menyimpan salinan terbatas hasil crop mentah
     * dan gambar hasil proses untuk pratinjau serta pemrosesan ulang di jendela hasil OCR.
     */
    suspend fun recognizeFromCropWithPreview(
        sourceBitmap: Bitmap,
        cropRect: Rect,
        imageMode: OcrImageMode,
        sourceScript: OcrSourceScript = OcrSourceScript.AUTO,
        context: Context? = null,
    ): OcrProcessingOutput = withContext(Dispatchers.Default) {
        if (sourceBitmap.isRecycled || sourceBitmap.width <= 0 || sourceBitmap.height <= 0) {
            return@withContext OcrProcessingOutput(
                result = OcrResult.Error("Bitmap sumber tidak tersedia."),
                imageMode = imageMode,
                sourceScript = sourceScript,
            )
        }

        val safeLeft = cropRect.left.coerceIn(0, sourceBitmap.width - 1)
        val safeTop = cropRect.top.coerceIn(0, sourceBitmap.height - 1)
        val safeWidth = (cropRect.right - safeLeft).coerceIn(1, sourceBitmap.width - safeLeft)
        val safeHeight = (cropRect.bottom - safeTop).coerceIn(1, sourceBitmap.height - safeTop)

        var croppedBitmap: Bitmap? = null
        try {
            croppedBitmap = Bitmap.createBitmap(
                sourceBitmap,
                safeLeft,
                safeTop,
                safeWidth,
                safeHeight,
            )
            runOcrOnBitmap(
                baseBitmap = croppedBitmap,
                imageMode = imageMode,
                sourceScript = sourceScript,
                context = context,
                keepRawPreview = true,
                keepProcessedPreview = true,
            )
        } catch (t: Throwable) {
            OcrProcessingOutput(
                result = OcrResult.Error(t.message),
                imageMode = imageMode,
                sourceScript = sourceScript,
            )
        } finally {
            if (croppedBitmap != null && croppedBitmap !== sourceBitmap && !croppedBitmap.isRecycled) {
                croppedBitmap.recycle()
            }
        }
    }

    /**
     * Menjalankan ulang prapemrosesan dan OCR pada salinan bitmap crop yang dimiliki pemanggil
     * tanpa mendaur ulang [rawBitmap].
     */
    suspend fun recognizeFromBitmapWithPreview(
        rawBitmap: Bitmap,
        imageMode: OcrImageMode,
        sourceScript: OcrSourceScript = OcrSourceScript.AUTO,
        context: Context? = null,
    ): OcrProcessingOutput = withContext(Dispatchers.Default) {
        if (rawBitmap.isRecycled || rawBitmap.width <= 0 || rawBitmap.height <= 0) {
            return@withContext OcrProcessingOutput(
                result = OcrResult.Error("Bitmap sumber tidak tersedia."),
                imageMode = imageMode,
                sourceScript = sourceScript,
            )
        }
        runOcrOnBitmap(
            baseBitmap = rawBitmap,
            imageMode = imageMode,
            sourceScript = sourceScript,
            context = context,
            keepRawPreview = false,
            keepProcessedPreview = true,
        )
    }

    private suspend fun runOcrOnBitmap(
        baseBitmap: Bitmap,
        imageMode: OcrImageMode,
        sourceScript: OcrSourceScript,
        context: Context?,
        keepRawPreview: Boolean,
        keepProcessedPreview: Boolean,
    ): OcrProcessingOutput {
        var modeBitmap: Bitmap? = null
        var upscaledBitmap: Bitmap? = null
        var rawPreview: Bitmap? = null
        var processedPreview: Bitmap? = null
        var scaleFactor = 1

        return try {
            if (keepRawPreview) {
                rawPreview = OcrImageProcessor.createPreviewCopy(baseBitmap, MAX_RAW_PREVIEW_DIMENSION)
            }

            modeBitmap = OcrImageProcessor.applyMode(baseBitmap, imageMode)
            if (keepProcessedPreview) {
                processedPreview = OcrImageProcessor.createPreviewCopy(
                    modeBitmap,
                    MAX_PROCESSED_PREVIEW_DIMENSION,
                )
            }

            scaleFactor = OcrImageProcessor.computeUpscaleFactor(modeBitmap.width, modeBitmap.height)
            val ocrInputBitmap = if (scaleFactor > 1) {
                val targetW = modeBitmap.width * scaleFactor
                val targetH = modeBitmap.height * scaleFactor
                upscaledBitmap = Bitmap.createScaledBitmap(modeBitmap, targetW, targetH, true)
                upscaledBitmap
            } else {
                modeBitmap
            }

            val result = if (sourceScript == OcrSourceScript.ARABIC) {
                if (context == null) {
                    OcrResult.Error("Context diperlukan untuk OCR bahasa Arab.")
                } else {
                    ArabicTesseractRecognizer.recognize(context, ocrInputBitmap)
                }
            } else {
                val inputImage = InputImage.fromBitmap(ocrInputBitmap, 0)
                val chosenVisionText = recognizeWithMlKit(inputImage, sourceScript)
                val words = extractWordBoxes(chosenVisionText)
                val isRtl = OcrTextLayoutBuilder.containsArabic(chosenVisionText.text)
                val reconstructed = OcrTextLayoutBuilder.reconstruct(words, rightToLeft = isRtl)
                if (reconstructed.isBlank()) OcrResult.Empty else OcrResult.Success(reconstructed)
            }

            OcrProcessingOutput(
                result = result,
                imageMode = imageMode,
                sourceScript = sourceScript,
                rawCropPreview = rawPreview,
                processedPreview = processedPreview,
                upscaleFactor = scaleFactor,
            )
        } catch (t: Throwable) {
            OcrProcessingOutput(
                result = OcrResult.Error(t.message),
                imageMode = imageMode,
                sourceScript = sourceScript,
                rawCropPreview = rawPreview,
                processedPreview = processedPreview,
                upscaleFactor = scaleFactor,
            )
        } finally {
            if (upscaledBitmap != null && upscaledBitmap !== modeBitmap && upscaledBitmap !== baseBitmap && !upscaledBitmap.isRecycled) {
                upscaledBitmap.recycle()
            }
            if (modeBitmap != null && modeBitmap !== baseBitmap && !modeBitmap.isRecycled) {
                modeBitmap.recycle()
            }
        }
    }

    private suspend fun recognizeWithMlKit(
        inputImage: InputImage,
        sourceScript: OcrSourceScript,
    ): Text {
        return when (sourceScript) {
            OcrSourceScript.LATIN -> awaitTextRecognition(latinRecognizer, inputImage)
            OcrSourceScript.CHINESE -> awaitTextRecognition(chineseRecognizer, inputImage)
            OcrSourceScript.JAPANESE -> awaitTextRecognition(japaneseRecognizer, inputImage)
            OcrSourceScript.KOREAN -> awaitTextRecognition(koreanRecognizer, inputImage)
            OcrSourceScript.AUTO -> recognizeAutoMlKit(inputImage)
            OcrSourceScript.ARABIC -> awaitTextRecognition(latinRecognizer, inputImage)
        }
    }

    /**
     * Mode Otomatis (Latin, Chinese, Jepang, Korea):
     * 1. Cek model Chinese; jika ada Han, periksa apakah teks juga mengandung Kana (Jepang).
     * 2. Jika tidak ada Han, cek Korea (Hangul), lalu Jepang (Kana), selain itu Latin.
     */
    private suspend fun recognizeAutoMlKit(inputImage: InputImage): Text {
        val chineseResult = awaitTextRecognition(chineseRecognizer, inputImage)
        if (OcrTextLayoutBuilder.containsHan(chineseResult.text)) {
            val japaneseResult = awaitTextRecognition(japaneseRecognizer, inputImage)
            return if (OcrTextLayoutBuilder.containsJapaneseKana(japaneseResult.text)) {
                japaneseResult
            } else {
                chineseResult
            }
        }

        val koreanResult = awaitTextRecognition(koreanRecognizer, inputImage)
        if (OcrTextLayoutBuilder.containsHangul(koreanResult.text)) {
            return koreanResult
        }

        val japaneseResult = awaitTextRecognition(japaneseRecognizer, inputImage)
        if (OcrTextLayoutBuilder.containsJapaneseKana(japaneseResult.text)) {
            return japaneseResult
        }

        return awaitTextRecognition(latinRecognizer, inputImage)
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
