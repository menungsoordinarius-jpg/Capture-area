package com.example.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.WindowManager

/**
 * Mengelola siklus hidup overlay TYPE_ACCESSIBILITY_OVERLAY satu layar penuh tanpa bergeser.
 * Mode seleksi transparan tidak mengambil screenshot atau menahan bitmap layar penuh;
 * saat Simpan/Ambil Teks ditekan, overlay langsung disembunyikan agar layanan dapat
 * mengambil screenshot bersih dari layar yang sedang berjalan.
 */
class OverlayController(
    private val service: AccessibilityService,
    private val onSaveRequested: (viewRect: RectF, viewWidth: Int, viewHeight: Int) -> Unit,
    private val onExtractTextRequested: (viewRect: RectF, viewWidth: Int, viewHeight: Int) -> Unit,
    private val onStartLiveRequested: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int) -> Unit,
    private val onStartRecordRequested: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int, sourceWidth: Int, sourceHeight: Int) -> Unit,
    private val onOverlayClosed: () -> Unit,
) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var currentOverlayView: LensSelectionOverlayView? = null

    val isShowing: Boolean
        get() = currentOverlayView != null

    fun showTransparent(referenceWidth: Int, referenceHeight: Int) {
        dismissImmediately()

        val overlayView = LensSelectionOverlayView(
            context = service,
            screenshot = null,
            referenceWidth = referenceWidth,
            referenceHeight = referenceHeight,
            onSave = { viewRect, viewWidth, viewHeight, finishSaving ->
                finishSaving(true)
                hideForCleanCapture()
                onSaveRequested(viewRect, viewWidth, viewHeight)
            },
            onExtractText = { viewRect, viewWidth, viewHeight, finishProcessing ->
                finishProcessing()
                hideForCleanCapture()
                onExtractTextRequested(viewRect, viewWidth, viewHeight)
            },
            onStartLive = { cropRect, viewRect, viewWidth, viewHeight ->
                dismissImmediately()
                onStartLiveRequested(cropRect, viewRect, viewWidth, viewHeight)
            },
            onStartRecord = { cropRect, viewRect, viewWidth, viewHeight, sourceWidth, sourceHeight ->
                dismissImmediately()
                onStartRecordRequested(cropRect, viewRect, viewWidth, viewHeight, sourceWidth, sourceHeight)
            },
            onCancel = {
                dismissWithAnimation()
            },
        )

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Jangan geser overlay karena system bars (status bar / nav bar / cutout)
            setFitInsetsTypes(0)
            windowAnimations = 0
        }

        try {
            windowManager.addView(overlayView, params)
            currentOverlayView = overlayView
            overlayView.requestFocus()
            overlayView.playEnterAnimation()
        } catch (_: Throwable) {
            onOverlayClosed()
        }
    }

    fun dismissWithAnimation() {
        val view = currentOverlayView ?: return
        view.playExitAnimation {
            removeViewAndCleanup(view, notifyClosed = true)
        }
    }

    fun dismissImmediately() {
        val view = currentOverlayView ?: return
        removeViewAndCleanup(view, notifyClosed = true)
    }

    private fun hideForCleanCapture() {
        val view = currentOverlayView ?: return
        removeViewAndCleanup(view, notifyClosed = false)
    }

    private fun removeViewAndCleanup(view: LensSelectionOverlayView, notifyClosed: Boolean) {
        if (currentOverlayView !== view) return
        currentOverlayView = null
        runCatching { windowManager.removeViewImmediate(view) }
        view.releaseResources()
        if (notifyClosed) {
            onOverlayClosed()
        }
    }
}
