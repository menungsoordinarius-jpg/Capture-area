package com.example.ocr

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream

/**
 * Mesin OCR offline khusus huruf Arab menggunakan Tesseract4Android
 * dengan model ara.traineddata yang dibundel di assets/tessdata/.
 * Teks hasil disusun kanan-ke-kiri berdasarkan bounding box kata.
 */
object ArabicTesseractRecognizer {

    private const val TESS_DIR_NAME = "tesseract"
    private const val TESSDATA_DIR_NAME = "tessdata"
    private const val ARABIC_DATA_FILE = "ara.traineddata"
    private const val ARABIC_ASSET_PATH = "$TESSDATA_DIR_NAME/$ARABIC_DATA_FILE"
    private const val ARABIC_LANG_CODE = "ara"

    private val lock = Any()
    private var tessBaseApi: TessBaseAPI? = null
    private var initializedDirPath: String? = null

    fun recognize(context: Context, bitmap: Bitmap): OcrResult {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return OcrResult.Error("Bitmap sumber tidak tersedia.")
        }

        val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
            bitmap
        } else {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        }

        return try {
            synchronized(lock) {
                val api = ensureInitialized(context.applicationContext)
                api.setImage(argbBitmap)
                // Jalankan pengenalan untuk menghasilkan iterator kata beserta bounding box
                val fallbackText = api.utF8Text.orEmpty()
                val words = extractWordBoxes(api)
                api.clear()

                val reconstructed = if (words.isNotEmpty()) {
                    OcrTextLayoutBuilder.reconstruct(words, rightToLeft = true)
                } else {
                    fallbackText.trim()
                }

                if (reconstructed.isBlank()) {
                    OcrResult.Empty
                } else {
                    OcrResult.Success(reconstructed)
                }
            }
        } catch (t: Throwable) {
            OcrResult.Error(t.message)
        } finally {
            if (argbBitmap !== bitmap && !argbBitmap.isRecycled) {
                argbBitmap.recycle()
            }
        }
    }

    private fun ensureInitialized(appContext: Context): TessBaseAPI {
        val baseDir = File(appContext.filesDir, TESS_DIR_NAME)
        val tessDataDir = File(baseDir, TESSDATA_DIR_NAME)
        if (!tessDataDir.exists()) {
            tessDataDir.mkdirs()
        }

        val targetFile = File(tessDataDir, ARABIC_DATA_FILE)
        if (!targetFile.exists() || targetFile.length() == 0L) {
            val tempFile = File(tessDataDir, "$ARABIC_DATA_FILE.tmp")
            appContext.assets.open(ARABIC_ASSET_PATH).use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }
        }

        val existing = tessBaseApi
        if (existing != null && initializedDirPath == baseDir.absolutePath) {
            return existing
        }

        runCatching { existing?.recycle() }

        val api = TessBaseAPI()
        val ok = api.init(baseDir.absolutePath, ARABIC_LANG_CODE)
        if (!ok) {
            api.recycle()
            throw IllegalStateException("Gagal menginisialisasi Tesseract bahasa Arab.")
        }
        api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        tessBaseApi = api
        initializedDirPath = baseDir.absolutePath
        return api
    }

    private fun extractWordBoxes(api: TessBaseAPI): List<OcrWordBox> {
        val iterator = api.resultIterator ?: return emptyList()
        val words = mutableListOf<OcrWordBox>()
        try {
            iterator.begin()
            do {
                val wordText = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim()
                val rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                if (!wordText.isNullOrEmpty() && rect != null && rect.width() > 0 && rect.height() > 0) {
                    words.add(
                        OcrWordBox(
                            text = wordText,
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                        ),
                    )
                }
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
        } finally {
            runCatching { iterator.delete() }
        }
        return words
    }
}
