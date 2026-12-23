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
 * Mengelola siklus hidup overlay TYPE_ACCESSIBILITY_OVERLAY satu layar penuh tanpa bergeser,
 * serta memastikan bitmap layar penuh selalu didaur ulang begitu overlay ditutup.
 */
class OverlayController(
    private val service: AccessibilityService,
    private val onSaveRequested: (fullBitmap: Bitmap, cropRect: Rect, onComplete: (Boolean) -> Unit) -> Unit,
    private val onExtractTextRequested: (fullBitmap: Bitmap, cropRect: Rect, onComplete: () -> Unit) -> Unit,
    private val onStartLiveRequested: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int) -> Unit,
    private val onStartRecordRequested: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int, sourceWidth: Int, sourceHeight: Int) -> Unit,
    private val onOverlayClosed: () -> Unit,
) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private var currentOverlayView: LensSelectionOverlayView? = null
    private var currentBitmap: Bitmap? = null

    val isShowing: Boolean
        get() = currentOverlayView != null

    fun show(screenshotBitmap: Bitmap) {
        // Pastikan tidak ada overlay lama yang tertinggal
        dismissImmediately()

        currentBitmap = screenshotBitmap

        val overlayView = LensSelectionOverlayView(
            context = service,
            screenshot = screenshotBitmap,
            onSave = { cropRect, finishSaving ->
                val bmp = currentBitmap
                if (bmp == null || bmp.isRecycled) {
                    finishSaving(false)
                    dismissWithAnimation()
                    return@LensSelectionOverlayView
                }
                onSaveRequested(bmp, cropRect) { success ->
                    finishSaving(success)
                    dismissWithAnimation()
                }
            },
            onExtractText = { cropRect, finishProcessing ->
                val bmp = currentBitmap
                if (bmp == null || bmp.isRecycled) {
                    finishProcessing()
                    dismissWithAnimation()
                    return@LensSelectionOverlayView
                }
                onExtractTextRequested(bmp, cropRect) {
                    finishProcessing()
                    dismissWithAnimation()
                }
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
            releaseBitmapAndReference()
            onOverlayClosed()
        }
    }

    fun dismissWithAnimation() {
        val view = currentOverlayView ?: return
        view.playExitAnimation {
            removeViewAndCleanup(view)
        }
    }

    fun dismissImmediately() {
        val view = currentOverlayView
        if (view != null) {
            removeViewAndCleanup(view)
        } else {
            releaseBitmapAndReference()
        }
    }

    private fun removeViewAndCleanup(view: LensSelectionOverlayView) {
        if (currentOverlayView !== view) return
        currentOverlayView = null
        runCatching { windowManager.removeViewImmediate(view) }
        view.releaseResources()
        releaseBitmapAndReference()
        onOverlayClosed()
    }

    private fun releaseBitmapAndReference() {
        val bitmap = currentBitmap
        currentBitmap = null
        if (bitmap != null && !bitmap.isRecycled) {
            bitmap.recycle()
        }
    }
}
