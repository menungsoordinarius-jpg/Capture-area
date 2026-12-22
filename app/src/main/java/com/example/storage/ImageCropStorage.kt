package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.example.processor.CaptureOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bertanggung jawab memotong bitmap asli pada resolusi piksel penuh (tanpa scaling)
 * dan menyimpan HANYA hasil crop sebagai PNG lossless ke folder Pictures/TangkapArea via MediaStore.
 */
object ImageCropStorage {

    private const val RELATIVE_FOLDER = "TangkapArea"
    private const val FILE_PREFIX = "TangkapArea_"
    private const val MIME_PNG = "image/png"

    /**
     * Memotong [sourceBitmap] berdasarkan [cropRect] dan menyimpannya ke MediaStore sebagai PNG.
     * Tidak pernah menyimpan gambar layar penuh.
     *
     * Catatan memori: [cropped] selalu di-recycle di blok `finally` sebelum kembali.
     */
    suspend fun cropAndSavePng(
        context: Context,
        sourceBitmap: Bitmap,
        cropRect: Rect,
    ): Result<CaptureOutput> = withContext(Dispatchers.IO) {
        val safeLeft = cropRect.left.coerceIn(0, sourceBitmap.width - 1)
        val safeTop = cropRect.top.coerceIn(0, sourceBitmap.height - 1)
        val safeWidth = (cropRect.right - safeLeft).coerceIn(1, sourceBitmap.width - safeLeft)
        val safeHeight = (cropRect.bottom - safeTop).coerceIn(1, sourceBitmap.height - safeTop)

        var croppedBitmap: Bitmap? = null
        var insertedUri: Uri? = null

        try {
            // Crop langsung dari bitmap ARGB_8888 asli tanpa filter/scaling
            croppedBitmap = Bitmap.createBitmap(
                sourceBitmap,
                safeLeft,
                safeTop,
                safeWidth,
                safeHeight,
            )

            val fileName = buildFileName()
            val resolver = context.contentResolver
            val relativePath = "${Environment.DIRECTORY_PICTURES}/$RELATIVE_FOLDER"

            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, MIME_PNG)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.WIDTH, safeWidth)
                put(MediaStore.Images.Media.HEIGHT, safeHeight)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            insertedUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IOException("Gagal membuat entri MediaStore."))

            resolver.openOutputStream(insertedUri)?.use { outputStream ->
                val compressed = croppedBitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
                if (!compressed) {
                    throw IOException("Gagal mengompres bitmap hasil crop ke PNG.")
                }
                outputStream.flush()
            } ?: throw IOException("Gagal membuka OutputStream MediaStore.")

            val publishValues = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)

            Result.success(
                CaptureOutput(
                    savedUri = insertedUri,
                    widthPx = safeWidth,
                    heightPx = safeHeight,
                    displayName = fileName,
                ),
            )
        } catch (t: Throwable) {
            if (insertedUri != null) {
                runCatching { context.contentResolver.delete(insertedUri, null, null) }
            }
            Result.failure(t)
        } finally {
            // Pastikan bitmap hasil crop segera dibebaskan dari memori
            if (croppedBitmap != null && croppedBitmap !== sourceBitmap && !croppedBitmap.isRecycled) {
                croppedBitmap.recycle()
            }
        }
    }

    private fun buildFileName(): String {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        return "${FILE_PREFIX}${timestamp}.png"
    }
}
