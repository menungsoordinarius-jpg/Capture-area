package com.example.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.example.R
import com.example.ocr.OcrRecognizer
import com.example.ocr.OcrResultActivity
import com.example.overlay.OverlayController
import com.example.storage.ImageCropStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.Executors

/**
 * AccessibilityService utama untuk:
 * 1. Menutup panel notifikasi via GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE.
 * 2. Menunggu ~500 ms agar animasi panel selesai sepenuhnya.
 * 3. Mengambil tangkapan layar penuh via takeScreenshot().
 * 4. Menyalin HardwareBuffer ke ARGB_8888 tanpa scaling dan langsung menutup buffer.
 * 5. Menampilkan overlay TYPE_ACCESSIBILITY_OVERLAY beku untuk seleksi area.
 * 6. Menyimpan hanya area hasil crop sebagai PNG ke MediaStore dan membebaskan memori.
 */
class ScreenCaptureAccessibilityService : AccessibilityService() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceJob)
    private val screenshotExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var pendingCaptureJob: Job? = null
    private var overlayController: OverlayController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlayController = OverlayController(
            service = this,
            onSaveRequested = ::handleSaveCrop,
            onExtractTextRequested = ::handleExtractText,
            onOverlayClosed = ::handleOverlayClosed,
        )
        CaptureSessionBridge.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Sengaja tidak membaca event layar apa pun demi privasi & performa.
    }

    override fun onInterrupt() {
        dismissAndCleanup()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        dismissAndCleanup()
        CaptureSessionBridge.detachService(this)
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        dismissAndCleanup()
        CaptureSessionBridge.detachService(this)
        screenshotExecutor.shutdownNow()
        serviceScope.cancel()
        super.onDestroy()
    }

    /**
     * Memulai alur penangkapan layar:
     * tutup panel notifikasi -> tunggu ~500 ms -> takeScreenshot().
     */
    fun startCaptureFlow(dismissShadeFirst: Boolean = true) {
        if (CaptureSessionBridge.isCaptureActive.value || overlayController?.isShowing == true) {
            showToast(getString(R.string.toast_capture_busy))
            return
        }

        pendingCaptureJob?.cancel()
        CaptureSessionBridge.setCaptureActive(true)

        pendingCaptureJob = serviceScope.launch {
            if (dismissShadeFirst) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                // Tunggu ~500 ms agar panel notifikasi/Quick Settings benar-benar menghilang
                delay(SHADE_DISMISS_DELAY_MS)
            } else {
                // Jeda singkat saat dipicu dari dalam aplikasi agar ripple/dialog selesai
                delay(IN_APP_CAPTURE_DELAY_MS)
            }

            requestHardwareScreenshot()
        }
    }

    private fun requestHardwareScreenshot() {
        takeScreenshot(
            Display.DEFAULT_DISPLAY,
            screenshotExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val softwareBitmap = copyHardwareBufferToArgb8888(screenshot)
                    if (softwareBitmap == null) {
                        mainHandler.post {
                            CaptureSessionBridge.setCaptureActive(false)
                            showToast(getString(R.string.toast_capture_failed))
                        }
                        return
                    }

                    mainHandler.post {
                        val controller = overlayController
                        if (controller == null) {
                            safeRecycle(softwareBitmap)
                            CaptureSessionBridge.setCaptureActive(false)
                            return@post
                        }
                        controller.show(softwareBitmap)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    mainHandler.post {
                        CaptureSessionBridge.setCaptureActive(false)
                        showToast(getString(R.string.toast_capture_failed))
                    }
                }
            },
        )
    }

    /**
     * Menyalin HardwareBuffer hasil takeScreenshot ke Bitmap ARGB_8888 tanpa scaling,
     * serta langsung menutup HardwareBuffer dan membebaskan wrapper bitmap.
     */
    private fun copyHardwareBufferToArgb8888(screenshot: ScreenshotResult): Bitmap? {
        val hardwareBuffer = screenshot.hardwareBuffer
        val colorSpace = screenshot.colorSpace
        var wrappedBitmap: Bitmap? = null

        return try {
            wrappedBitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, colorSpace)
            wrappedBitmap?.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Throwable) {
            null
        } finally {
            safeRecycle(wrappedBitmap)
            runCatching { hardwareBuffer.close() }
        }
    }

    private fun handleSaveCrop(
        fullBitmap: Bitmap,
        cropRect: Rect,
        onComplete: (Boolean) -> Unit,
    ) {
        serviceScope.launch {
            val result = ImageCropStorage.cropAndSavePng(
                context = applicationContext,
                sourceBitmap = fullBitmap,
                cropRect = cropRect,
            )

            result.onSuccess { output ->
                showToast(
                    getString(
                        R.string.toast_save_success,
                        output.widthPx,
                        output.heightPx,
                    ),
                )
                onComplete(true)
            }.onFailure {
                showToast(getString(R.string.toast_save_failed))
                onComplete(false)
            }
        }
    }

    private fun handleExtractText(
        fullBitmap: Bitmap,
        cropRect: Rect,
        onComplete: () -> Unit,
    ) {
        serviceScope.launch {
            val result = OcrRecognizer.recognizeFromCrop(
                sourceBitmap = fullBitmap,
                cropRect = cropRect,
            )
            onComplete()
            val intent = OcrResultActivity.createIntent(applicationContext, result)
            runCatching { startActivity(intent) }
        }
    }

    private fun handleOverlayClosed() {
        CaptureSessionBridge.setCaptureActive(false)
    }

    private fun dismissAndCleanup() {
        pendingCaptureJob?.cancel()
        pendingCaptureJob = null
        overlayController?.dismissImmediately()
        CaptureSessionBridge.setCaptureActive(false)
    }

    private fun showToast(message: String) {
        Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
    }

    private fun safeRecycle(bitmap: Bitmap?) {
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }

    companion object {
        private const val SHADE_DISMISS_DELAY_MS = 520L
        private const val IN_APP_CAPTURE_DELAY_MS = 220L
    }
}
