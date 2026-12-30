package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import com.example.overlay.CoordinateMapper
import com.example.R
import com.example.live.LiveTranslationController
import com.example.ocr.OcrRecognizer
import com.example.ocr.OcrResultActivity
import com.example.ocr.OcrSessionPayload
import com.example.overlay.OverlayController
import com.example.record.RecordOverlayController
import com.example.record.RecordPermissionActivity
import com.example.record.RecordRequest
import com.example.storage.ImageCropStorage
import com.example.translate.TranslationPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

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
    private var liveController: LiveTranslationController? = null
    private var recordOverlayController: RecordOverlayController? = null
    private var screenOffReceiverRegistered = false

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                stopLiveMode(showStoppedToast = false)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        overlayController = OverlayController(
            service = this,
            onSaveRequested = ::handleSaveCrop,
            onExtractTextRequested = ::handleExtractText,
            onStartLiveRequested = ::handleStartLive,
            onStartRecordRequested = ::handleStartRecord,
            onOverlayClosed = ::handleOverlayClosed,
        )
        liveController = LiveTranslationController(
            service = this,
            scope = serviceScope,
            captureScreenshotBitmap = ::captureSingleScreenshotBitmap,
            onStopped = ::handleLiveStopped,
        )
        recordOverlayController = RecordOverlayController(this)
        CaptureSessionBridge.attachService(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = liveController
        if (live != null && live.isActive && newConfig.orientation != live.currentOrientation) {
            live.stop()
            showToast(getString(R.string.live_stopped_orientation_toast))
        }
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
     * Memulai alur seleksi tanpa membekukan layar:
     * 1. Jika dari tile: tutup panel via GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE tanpa membuka Activity.
     * 2. Tunggu ~500 ms, lalu periksa apakah panel masih terbuka lewat AccessibilityWindowInfo.
     * 3. Hanya jika panel masih terbuka (kasus Infinix), panggil fallback startActivityAndCollapse.
     * 4. Tampilkan overlay seleksi transparan TYPE_ACCESSIBILITY_OVERLAY pada resolusi asli layar.
     */
    fun startCaptureFlow(
        dismissShadeFirst: Boolean = true,
        captureDelayMs: Long? = null,
    ) {
        if (CaptureSessionBridge.isCaptureActive.value || overlayController?.isShowing == true) {
            showToast(getString(R.string.toast_capture_busy))
            return
        }

        pendingCaptureJob?.cancel()
        CaptureSessionBridge.setCaptureActive(true)

        pendingCaptureJob = serviceScope.launch {
            if (dismissShadeFirst) {
                performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                delay(captureDelayMs ?: SHADE_DISMISS_DELAY_MS)

                if (isNotificationShadeStillOpen()) {
                    val collapsed = CaptureSessionBridge.requestCollapseShadeViaTile()
                    if (collapsed) {
                        // Lanjutan alur ditangani oleh resumeCaptureAfterTrampoline()
                        return@launch
                    }
                }
            } else {
                delay(captureDelayMs ?: IN_APP_CAPTURE_DELAY_MS)
            }

            showTransparentSelectionOverlay()
        }
    }

    /**
     * Melanjutkan alur setelah fallback Activity transparan selesai menutup panel (Infinix XOS).
     * Tidak memanggil GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE ataupun startActivityAndCollapse lagi.
     */
    fun resumeCaptureAfterTrampoline(captureDelayMs: Long) {
        if (overlayController?.isShowing == true) return
        pendingCaptureJob?.cancel()
        CaptureSessionBridge.setCaptureActive(true)
        pendingCaptureJob = serviceScope.launch {
            delay(captureDelayMs)
            showTransparentSelectionOverlay()
        }
    }

    private fun showTransparentSelectionOverlay() {
        val controller = overlayController
        if (controller == null) {
            CaptureSessionBridge.setCaptureActive(false)
            return
        }
        val (screenW, screenH) = getRealDisplaySize()
        controller.showTransparent(
            referenceWidth = screenW,
            referenceHeight = screenH,
        )
    }

    private fun isNotificationShadeStillOpen(): Boolean {
        val (screenW, screenH) = getRealDisplaySize()
        val rect = Rect()
        val snapshots = runCatching {
            windows.orEmpty().map { window ->
                window.getBoundsInScreen(rect)
                WindowSnapshot(
                    isSystemType = window.type == AccessibilityWindowInfo.TYPE_SYSTEM,
                    widthPx = rect.width(),
                    heightPx = rect.height(),
                    isActive = window.isActive,
                    isFocused = window.isFocused,
                )
            }
        }.getOrDefault(emptyList())
        return ShadeStateDetector.isShadeLikelyOpen(
            windows = snapshots,
            screenWidthPx = screenW,
            screenHeightPx = screenH,
        )
    }

    private fun getRealDisplaySize(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bounds = wm.maximumWindowMetrics.bounds
        val w = bounds.width().coerceAtLeast(resources.displayMetrics.widthPixels)
        val h = bounds.height().coerceAtLeast(resources.displayMetrics.heightPixels)
        return w to h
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
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        serviceScope.launch {
            var fullBitmap: Bitmap? = null
            try {
                // Tunggu overlay benar-benar hilang dari layar sebelum takeScreenshot
                delay(OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS)
                fullBitmap = captureSingleScreenshotBitmap()
                if (fullBitmap == null) {
                    showToast(getString(R.string.toast_capture_failed))
                    return@launch
                }

                val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
                    viewRect = viewRect,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                    bitmapWidth = fullBitmap.width,
                    bitmapHeight = fullBitmap.height,
                )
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
                }.onFailure {
                    showToast(getString(R.string.toast_save_failed))
                }
            } finally {
                safeRecycle(fullBitmap)
                CaptureSessionBridge.setCaptureActive(false)
            }
        }
    }

    private fun handleExtractText(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        serviceScope.launch {
            var fullBitmap: Bitmap? = null
            try {
                // Tunggu overlay benar-benar hilang dari layar sebelum takeScreenshot
                delay(OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS)
                fullBitmap = captureSingleScreenshotBitmap()
                if (fullBitmap == null) {
                    showToast(getString(R.string.toast_capture_failed))
                    return@launch
                }

                val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
                    viewRect = viewRect,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                    bitmapWidth = fullBitmap.width,
                    bitmapHeight = fullBitmap.height,
                )
                val prefs = TranslationPreferences(applicationContext)
                val imageMode = prefs.getImageMode()
                val sourceScript = prefs.getOcrSourceScript()
                val output = OcrRecognizer.recognizeFromCropWithPreview(
                    sourceBitmap = fullBitmap,
                    cropRect = cropRect,
                    imageMode = imageMode,
                    sourceScript = sourceScript,
                    context = applicationContext,
                )
                val payload = OcrSessionPayload(
                    result = output.result,
                    imageMode = output.imageMode,
                    sourceScript = output.sourceScript,
                    rawCropBitmap = output.rawCropPreview,
                    processedPreviewBitmap = output.processedPreview,
                    upscaleFactor = output.upscaleFactor,
                )
                val intent = OcrResultActivity.createIntent(applicationContext, payload)
                runCatching { startActivity(intent) }
            } finally {
                safeRecycle(fullBitmap)
                CaptureSessionBridge.setCaptureActive(false)
            }
        }
    }

    private fun handleStartLive(
        cropRect: Rect,
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
    ) {
        val live = liveController ?: return
        registerScreenOffReceiver()
        CaptureSessionBridge.setLiveActive(true)
        live.start(
            cropRect = cropRect,
            viewRect = viewRect,
            viewportWidth = viewWidth,
            viewportHeight = viewHeight,
            orientation = resources.configuration.orientation,
        )
    }

    private fun handleStartRecord(
        cropRect: Rect,
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        sourceWidth: Int,
        sourceHeight: Int,
    ) {
        val request = RecordRequest(
            cropRect = cropRect,
            viewRect = viewRect,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            orientation = resources.configuration.orientation,
            densityDpi = resources.displayMetrics.densityDpi,
        )
        val intent = RecordPermissionActivity.createIntent(applicationContext, request)
        runCatching { startActivity(intent) }
    }

    fun showRecordCountdown(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        secondsLeft: Int,
    ) {
        recordOverlayController?.showCountdown(viewRect, viewWidth, viewHeight, secondsLeft)
    }

    fun showRecordOverlay(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        onStopRequested: () -> Unit,
    ) {
        recordOverlayController?.showRecordingControls(
            selectionViewRect = viewRect,
            viewportWidth = viewWidth,
            viewportHeight = viewHeight,
            onStopRequested = onStopRequested,
        )
    }

    fun updateRecordDuration(formattedDuration: String) {
        recordOverlayController?.updateDuration(formattedDuration)
    }

    fun dismissRecordOverlay() {
        recordOverlayController?.dismiss()
    }

    fun stopLiveMode(showStoppedToast: Boolean = false) {
        val live = liveController
        val wasActive = live?.isActive == true
        live?.stop()
        if (showStoppedToast && wasActive) {
            showToast(getString(R.string.live_stopped_toast))
        }
    }

    private fun handleLiveStopped() {
        unregisterScreenOffReceiver()
        CaptureSessionBridge.setLiveActive(false)
    }

    private suspend fun captureSingleScreenshotBitmap(): Bitmap? =
        suspendCancellableCoroutine { continuation ->
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val softwareBitmap = copyHardwareBufferToArgb8888(screenshot)
                        if (continuation.isActive) {
                            continuation.resume(softwareBitmap)
                        } else {
                            safeRecycle(softwareBitmap)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (continuation.isActive) {
                            continuation.resume(null)
                        }
                    }
                },
            )
        }

    private fun registerScreenOffReceiver() {
        if (screenOffReceiverRegistered) return
        runCatching {
            registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            screenOffReceiverRegistered = true
        }
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        runCatching { unregisterReceiver(screenOffReceiver) }
        screenOffReceiverRegistered = false
    }

    private fun handleOverlayClosed() {
        CaptureSessionBridge.setCaptureActive(false)
    }

    private fun dismissAndCleanup() {
        pendingCaptureJob?.cancel()
        pendingCaptureJob = null
        liveController?.stop(notify = false)
        recordOverlayController?.dismiss()
        unregisterScreenOffReceiver()
        CaptureSessionBridge.setLiveActive(false)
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
        private const val SHADE_DISMISS_DELAY_MS = 500L
        private const val IN_APP_CAPTURE_DELAY_MS = 220L
        private const val OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS = 160L
    }
}
