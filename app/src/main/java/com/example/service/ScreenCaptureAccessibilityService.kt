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
import android.util.Log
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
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
        CaptureSessionBridge.setCaptureActive(false)
        CaptureSessionBridge.attachService(this)
        Log.i(LOG_TAG, "ScreenCaptureAccessibilityService terhubung")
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
        val overlayShowing = overlayController?.isShowing == true
        val bridgeActive = CaptureSessionBridge.isCaptureActive.value
        val jobActive = pendingCaptureJob?.isActive == true
        Log.i(
            LOG_TAG,
            "startCaptureFlow(dismissShadeFirst=$dismissShadeFirst, delay=$captureDelayMs, overlayShowing=$overlayShowing, bridgeActive=$bridgeActive, jobActive=$jobActive)",
        )

        if (overlayShowing) {
            Log.i(LOG_TAG, "Overlay sudah terpasang — tampilkan toast sibuk")
            showToast(getString(R.string.toast_capture_busy))
            return
        }

        if (bridgeActive || jobActive) {
            Log.w(LOG_TAG, "Status aktif tetapi overlay tidak ada — reset dan mulai ulang")
            pendingCaptureJob?.cancel()
            pendingCaptureJob = null
            CaptureSessionBridge.setCaptureActive(false)
        }

        pendingCaptureJob = serviceScope.launch {
            try {
                if (dismissShadeFirst) {
                    val dismissed = runCatching {
                        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
                    }.onFailure {
                        Log.w(LOG_TAG, "GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE gagal", it)
                    }.getOrDefault(false)
                    Log.i(LOG_TAG, "GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE dipanggil (result=$dismissed)")

                    delay(captureDelayMs ?: SHADE_DISMISS_DELAY_MS)

                    val shadeOpen = isNotificationShadeStillOpen()
                    Log.i(LOG_TAG, "Cek panel setelah jeda: shadeStillOpen=$shadeOpen")
                    if (shadeOpen) {
                        val collapsed = CaptureSessionBridge.requestCollapseShadeViaTile()
                        Log.i(LOG_TAG, "Fallback collapseShadeWithTrampoline result=$collapsed")
                        if (collapsed) {
                            // Tunggu resumeCaptureAfterTrampoline; jika dibatalkan oleh sistem, lanjutkan setelah timeout
                            delay(TRAMPOLINE_FALLBACK_TIMEOUT_MS)
                            Log.w(LOG_TAG, "Timeout menunggu fallback Activity penutup panel — tetap tampilkan overlay")
                        }
                    }
                } else {
                    delay(captureDelayMs ?: IN_APP_CAPTURE_DELAY_MS)
                }

                showTransparentSelectionOverlay()
            } catch (ce: CancellationException) {
                Log.d(LOG_TAG, "startCaptureFlow dibatalkan")
                throw ce
            } catch (t: Throwable) {
                Log.e(LOG_TAG, "startCaptureFlow gagal", t)
                CaptureSessionBridge.setCaptureActive(false)
                showToast(getString(R.string.toast_overlay_attach_failed))
            } finally {
                if (overlayController?.isShowing != true) {
                    CaptureSessionBridge.setCaptureActive(false)
                }
            }
        }
    }

    /**
     * Melanjutkan alur setelah fallback Activity transparan selesai menutup panel (Infinix XOS).
     * Tidak memanggil GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE ataupun startActivityAndCollapse lagi.
     */
    fun resumeCaptureAfterTrampoline(captureDelayMs: Long) {
        Log.i(LOG_TAG, "resumeCaptureAfterTrampoline(delay=$captureDelayMs, overlayShowing=${overlayController?.isShowing == true})")
        if (overlayController?.isShowing == true) return
        pendingCaptureJob?.cancel()
        CaptureSessionBridge.setCaptureActive(false)
        pendingCaptureJob = serviceScope.launch {
            try {
                delay(captureDelayMs)
                showTransparentSelectionOverlay()
            } catch (ce: CancellationException) {
                Log.d(LOG_TAG, "resumeCaptureAfterTrampoline dibatalkan")
                throw ce
            } catch (t: Throwable) {
                Log.e(LOG_TAG, "resumeCaptureAfterTrampoline gagal", t)
                CaptureSessionBridge.setCaptureActive(false)
                showToast(getString(R.string.toast_overlay_attach_failed))
            } finally {
                if (overlayController?.isShowing != true) {
                    CaptureSessionBridge.setCaptureActive(false)
                }
            }
        }
    }

    private fun showTransparentSelectionOverlay() {
        val controller = overlayController
        if (controller == null) {
            Log.e(LOG_TAG, "overlayController null — gagal menampilkan overlay")
            CaptureSessionBridge.setCaptureActive(false)
            showToast(getString(R.string.toast_overlay_attach_failed))
            return
        }
        val (screenW, screenH) = getRealDisplaySize()
        Log.i(LOG_TAG, "Menampilkan overlay seleksi pada resolusi ${screenW}x${screenH}")
        val attached = controller.showTransparent(
            referenceWidth = screenW,
            referenceHeight = screenH,
        )
        val isActuallyShowing = attached && controller.isShowing
        CaptureSessionBridge.setCaptureActive(isActuallyShowing)
        if (!isActuallyShowing) {
            Log.e(LOG_TAG, "Overlay gagal terpasang (attached=$attached, isShowing=${controller.isShowing})")
            showToast(getString(R.string.toast_overlay_attach_failed))
        } else {
            Log.i(LOG_TAG, "Overlay seleksi aktif dan siap menerima sentuhan")
        }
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
        // Overlay sudah dilepas oleh hideForCleanCapture sebelum callback ini dipanggil
        CaptureSessionBridge.setCaptureActive(false)
        serviceScope.launch {
            var fullBitmap: Bitmap? = null
            try {
                // Tunggu overlay benar-benar hilang dari layar sebelum takeScreenshot
                delay(OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS)
                Log.i(LOG_TAG, "Mengambil screenshot untuk Simpan")
                fullBitmap = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
                    captureSingleScreenshotBitmap()
                }
                if (fullBitmap == null) {
                    Log.w(LOG_TAG, "Screenshot Simpan null atau timeout")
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
        // Overlay sudah dilepas oleh hideForCleanCapture sebelum callback ini dipanggil
        CaptureSessionBridge.setCaptureActive(false)
        serviceScope.launch {
            var fullBitmap: Bitmap? = null
            try {
                // Tunggu overlay benar-benar hilang dari layar sebelum takeScreenshot
                delay(OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS)
                Log.i(LOG_TAG, "Mengambil screenshot untuk OCR")
                fullBitmap = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
                    captureSingleScreenshotBitmap()
                }
                if (fullBitmap == null) {
                    Log.w(LOG_TAG, "Screenshot OCR null atau timeout")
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
                    .onFailure {
                        Log.e(LOG_TAG, "Gagal membuka OcrResultActivity", it)
                        showToast(getString(R.string.ocr_error_message))
                    }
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
        CaptureSessionBridge.setCaptureActive(false)
        val live = liveController ?: return
        Log.i(LOG_TAG, "Memulai mode Live untuk area $cropRect")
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
        CaptureSessionBridge.setCaptureActive(false)
        Log.i(LOG_TAG, "Membuka RecordPermissionActivity untuk area $cropRect")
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
            .onFailure {
                Log.e(LOG_TAG, "Gagal membuka RecordPermissionActivity", it)
                showToast(getString(R.string.record_failed_toast))
            }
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
            try {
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
                            Log.w(LOG_TAG, "takeScreenshot onFailure errorCode=$errorCode")
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    },
                )
            } catch (t: Throwable) {
                Log.e(LOG_TAG, "takeScreenshot melempar exception", t)
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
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
        private const val LOG_TAG = "TangkapAreaFlow"
        private const val SHADE_DISMISS_DELAY_MS = 500L
        private const val IN_APP_CAPTURE_DELAY_MS = 220L
        private const val OVERLAY_HIDE_BEFORE_CAPTURE_DELAY_MS = 160L
        private const val TRAMPOLINE_FALLBACK_TIMEOUT_MS = 1_200L
        private const val SCREENSHOT_TIMEOUT_MS = 5_000L
    }
}
