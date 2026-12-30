package com.example.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import android.view.Gravity
import android.view.View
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
    private var attachListener: View.OnAttachStateChangeListener? = null
    private var isOverlayMounted = false

    val isShowing: Boolean
        get() {
            val view = currentOverlayView ?: return false
            return isOverlayMounted && (view.isAttachedToWindow || view.parent != null)
        }

    fun showTransparent(referenceWidth: Int, referenceHeight: Int): Boolean {
        if (currentOverlayView != null) {
            Log.w(LOG_TAG, "Overlay sebelumnya masih ada — bersihkan sebelum memasang baru")
            dismissImmediately()
        }

        Log.i(LOG_TAG, "Memasang overlay transparan ${referenceWidth}x${referenceHeight}")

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

        val listener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (currentOverlayView === v) {
                    isOverlayMounted = true
                    Log.i(LOG_TAG, "Overlay attached callback (${v.width}x${v.height})")
                }
            }

            override fun onViewDetachedFromWindow(v: View) {
                if (currentOverlayView === v) {
                    Log.w(LOG_TAG, "Overlay dilepas oleh sistem — mereset status")
                    currentOverlayView = null
                    isOverlayMounted = false
                    attachListener = null
                    v.removeOnAttachStateChangeListener(this)
                    overlayView.releaseResources()
                    onOverlayClosed()
                }
            }
        }
        overlayView.addOnAttachStateChangeListener(listener)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            // Jangan geser overlay karena system bars (status bar / nav bar / cutout)
            setFitInsetsTypes(0)
            windowAnimations = 0
        }

        return try {
            windowManager.addView(overlayView, params)
            currentOverlayView = overlayView
            attachListener = listener
            isOverlayMounted = overlayView.isAttachedToWindow || overlayView.parent != null
            if (!isOverlayMounted) {
                Log.e(LOG_TAG, "addView selesai tetapi view tidak terpasang ke window")
                overlayView.removeOnAttachStateChangeListener(listener)
                currentOverlayView = null
                attachListener = null
                runCatching { windowManager.removeViewImmediate(overlayView) }
                overlayView.releaseResources()
                onOverlayClosed()
                false
            } else {
                Log.i(
                    LOG_TAG,
                    "addView overlay berhasil (attached=${overlayView.isAttachedToWindow}, hasParent=${overlayView.parent != null})",
                )
                overlayView.requestFocus()
                overlayView.playEnterAnimation()
                true
            }
        } catch (t: Throwable) {
            Log.e(LOG_TAG, "addView overlay gagal", t)
            overlayView.removeOnAttachStateChangeListener(listener)
            currentOverlayView = null
            attachListener = null
            isOverlayMounted = false
            runCatching { windowManager.removeViewImmediate(overlayView) }
            overlayView.releaseResources()
            onOverlayClosed()
            false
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
        Log.i(LOG_TAG, "Overlay dilepas (notifyClosed=$notifyClosed)")
        attachListener?.let { view.removeOnAttachStateChangeListener(it) }
        attachListener = null
        currentOverlayView = null
        isOverlayMounted = false
        runCatching { windowManager.removeViewImmediate(view) }
            .onFailure { Log.w(LOG_TAG, "removeViewImmediate gagal", it) }
        view.releaseResources()
        if (notifyClosed) {
            onOverlayClosed()
        }
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaFlow"
    }
}
