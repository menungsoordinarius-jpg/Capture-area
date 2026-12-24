package com.example.live

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.overlay.FrameRect
import com.example.overlay.OuterFrameGeometry
import kotlin.math.roundToInt

/**
 * Mengelola tiga overlay TYPE_ACCESSIBILITY_OVERLAY ringan selama mode Live:
 * 1. Bingkai tipis transparan (100% tembus sentuhan).
 * 2. Balon terjemahan di atas bingkai (atau di bawah jika ruang atas sempit, 100% tembus sentuhan).
 * 3. Kontrol kecil Jeda/Lanjut dan Tutup di luar area terpilih (hanya tombol ini yang menerima sentuhan).
 */
class LiveSubtitleOverlayController(
    private val service: AccessibilityService,
    private val onTogglePause: () -> Unit,
    private val onClose: () -> Unit,
) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = service.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun dpInt(value: Float): Int = (value * density).toInt()

    private val sansTypeface: Typeface =
        ResourcesCompat.getFont(service, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT
    private val subtitleTypeface: Typeface =
        ResourcesCompat.getFont(service, R.font.roboto) ?: Typeface.DEFAULT

    private var frameView: LiveFrameView? = null
    private var subtitleContainer: TextView? = null
    private var controlBar: LinearLayout? = null
    private var pauseButton: TextView? = null

    private var targetViewRect = RectF()
    private var screenWidth = 0
    private var screenHeight = 0
    private var safeTop = dpInt(32f)
    private var safeBottom = dpInt(24f)

    val isShowing: Boolean
        get() = frameView != null

    fun show(
        selectionViewRect: RectF,
        viewportWidth: Int,
        viewportHeight: Int,
    ) {
        dismiss()

        targetViewRect = RectF(selectionViewRect)
        screenWidth = if (viewportWidth > 0) viewportWidth else service.resources.displayMetrics.widthPixels
        screenHeight = if (viewportHeight > 0) viewportHeight else service.resources.displayMetrics.heightPixels

        val metricsInsets = windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() or
                    android.view.WindowInsets.Type.displayCutout(),
            )
        safeTop = maxOf(metricsInsets.top, dpInt(12f))
        safeBottom = maxOf(metricsInsets.bottom, dpInt(12f))

        // 1. Window bingkai tipis (tembus sentuhan sepenuhnya)
        val frame = LiveFrameView(service, targetViewRect)
        val frameParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
        }

        // 2. Window teks subtitle (latar gelap transparan, teks putih, tembus sentuhan)
        val subtitleView = buildSubtitleView()
        val subtitleParams = buildSubtitleLayoutParams(subtitleView)

        // 3. Window tombol kecil Jeda & Tutup (di luar area terpilih, hanya tombol yang bisa ditekan)
        val controls = buildControlBar()
        val controlParams = buildControlLayoutParams(controls)

        try {
            windowManager.addView(frame, frameParams)
            frameView = frame

            windowManager.addView(subtitleView, subtitleParams)
            subtitleContainer = subtitleView

            windowManager.addView(controls, controlParams)
            controlBar = controls
        } catch (_: Throwable) {
            dismiss()
        }
    }

    fun updateSubtitle(text: String) {
        val view = subtitleContainer ?: return
        if (text.isBlank()) {
            if (view.visibility != View.GONE) {
                view.text = ""
                view.visibility = View.GONE
            }
            return
        }

        val changed = view.text?.toString() != text
        if (changed) {
            view.text = text
        }
        if (view.visibility != View.VISIBLE) {
            view.visibility = View.VISIBLE
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(140L).start()
        }

        // Hitung ulang posisi di atas bingkai (atau di bawah jika ruang atas sempit)
        repositionSubtitle(view)
    }

    fun updatePausedState(paused: Boolean) {
        frameView?.setPaused(paused)
        pauseButton?.text = service.getString(
            if (paused) R.string.live_action_resume else R.string.live_action_pause,
        )
    }

    fun dismiss() {
        frameView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        subtitleContainer?.let { runCatching { windowManager.removeViewImmediate(it) } }
        controlBar?.let { runCatching { windowManager.removeViewImmediate(it) } }
        frameView = null
        subtitleContainer = null
        controlBar = null
        pauseButton = null
    }

    private fun buildSubtitleView(): TextView {
        return TextView(service).apply {
            text = ""
            visibility = View.GONE
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create(subtitleTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2f), 1f)
            maxLines = 4
            setPadding(dpInt(14f), dpInt(8f), dpInt(14f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12f)
                setColor(Color.argb(212, 9, 14, 24))
                setStroke(dpInt(1f), Color.argb(70, 255, 255, 255))
            }
            elevation = dp(4f)
        }
    }

    private fun buildSubtitleLayoutParams(subtitleView: TextView): WindowManager.LayoutParams {
        val maxWidth = (screenWidth - dpInt(24f)).coerceAtLeast(dpInt(160f))
        val targetWidth = targetViewRect.width().toInt()
            .coerceIn(minOf(dpInt(200f), maxWidth), maxWidth)

        return WindowManager.LayoutParams(
            targetWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            x = computeCenteredX(targetWidth)
            y = computeSubtitleY(measureSubtitleHeight(subtitleView, targetWidth))
        }
    }

    private fun repositionSubtitle(subtitleView: TextView) {
        val lp = subtitleView.layoutParams as? WindowManager.LayoutParams ?: return
        val maxWidth = (screenWidth - dpInt(24f)).coerceAtLeast(dpInt(160f))
        val desiredWidth = targetViewRect.width().toInt()
            .coerceIn(minOf(dpInt(200f), maxWidth), maxWidth)

        val measuredH = measureSubtitleHeight(subtitleView, desiredWidth)
        val newX = computeCenteredX(desiredWidth)
        val newY = computeSubtitleY(measuredH)

        if (lp.width != desiredWidth || lp.x != newX || lp.y != newY) {
            lp.width = desiredWidth
            lp.x = newX
            lp.y = newY
            runCatching { windowManager.updateViewLayout(subtitleView, lp) }
        }
    }

    private fun measureSubtitleHeight(view: TextView, widthPx: Int): Int {
        val widthSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY)
        val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        view.measure(widthSpec, heightSpec)
        return view.measuredHeight.coerceAtLeast(dpInt(40f))
    }

    private fun computeCenteredX(boxWidth: Int): Int {
        val margin = dpInt(12f)
        val desired = (targetViewRect.centerX() - boxWidth / 2f).toInt()
        return desired.coerceIn(margin, (screenWidth - boxWidth - margin).coerceAtLeast(margin))
    }

    private fun computeSubtitleY(subtitleHeight: Int): Int {
        val gap = dpInt(10f)
        val spaceAbove = targetViewRect.top - safeTop - gap
        val spaceBelow = (screenHeight - safeBottom) - targetViewRect.bottom - gap

        // Prioritas: tampilkan di atas bingkai; jika ruang atas kurang, taruh di bawah bingkai
        return if (spaceAbove >= subtitleHeight) {
            (targetViewRect.top - gap - subtitleHeight).toInt()
        } else if (spaceBelow >= subtitleHeight) {
            (targetViewRect.bottom + gap).toInt()
        } else if (spaceAbove >= spaceBelow) {
            safeTop
        } else {
            (screenHeight - safeBottom - subtitleHeight).coerceAtLeast(safeTop)
        }
    }

    private fun buildControlBar(): LinearLayout {
        val bar = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpInt(4f), dpInt(4f), dpInt(4f), dpInt(4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(215, 11, 18, 32))
                setStroke(dpInt(1f), Color.argb(85, 255, 255, 255))
            }
            elevation = dp(8f)
        }

        val pause = TextView(service).apply {
            text = service.getString(R.string.live_action_pause)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(58f)
            setPadding(dpInt(12f), dpInt(6f), dpInt(12f), dpInt(6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(46, 56, 189, 248))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onTogglePause()
            }
        }
        pauseButton = pause

        val close = TextView(service).apply {
            text = service.getString(R.string.live_action_close)
            setTextColor(Color.argb(240, 248, 250, 252))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(58f)
            setPadding(dpInt(12f), dpInt(6f), dpInt(12f), dpInt(6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(56, 239, 68, 68))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dpInt(4f)
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onClose()
            }
        }

        bar.addView(pause)
        bar.addView(close)
        return bar
    }

    private fun buildControlLayoutParams(controls: LinearLayout): WindowManager.LayoutParams {
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        controls.measure(spec, spec)
        val barW = controls.measuredWidth.coerceAtLeast(dpInt(128f))
        val barH = controls.measuredHeight.coerceAtLeast(dpInt(56f))

        // Taruh tombol Jeda/Tutup di sisi yang berlawanan dengan balon subtitle agar tidak tumpang tindih
        val gap = dpInt(10f)
        val spaceAbove = targetViewRect.top - safeTop - gap
        val subtitleLikelyAbove = spaceAbove >= dpInt(64f)

        val xPos = (targetViewRect.right - barW).toInt()
            .coerceIn(dpInt(12f), (screenWidth - barW - dpInt(12f)).coerceAtLeast(dpInt(12f)))

        val yPos = if (subtitleLikelyAbove) {
            // Subtitle tampil di atas bingkai -> taruh kontrol di bagian atas layar yang jauh dari bingkai
            safeTop + dpInt(4f)
        } else {
            // Subtitle tampil di bawah bingkai -> taruh kontrol di bagian bawah aman
            (screenHeight - safeBottom - barH - dpInt(4f)).coerceAtLeast(safeTop)
        }

        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
            windowAnimations = 0
            x = xPos
            y = yPos
        }
    }

    /**
     * Bingkai garis tipis bersudut siku yang seluruh pikselnya digambar DI LUAR area crop
     * dengan jarak minimal 2 px. Sisi yang menempel di tepi layar disembunyikan.
     */
    private class LiveFrameView(
        context: Context,
        private val targetRect: RectF,
    ) : View(context) {

        private val density = resources.displayMetrics.density
        private val strokePx = maxOf(2, (1.5f * density).roundToInt().coerceAtMost(4))
        private val gapPx = maxOf(OuterFrameGeometry.MIN_GAP_PX, (2f * density).roundToInt())

        private val outerShadowPaint = Paint().apply {
            isAntiAlias = false
            color = Color.argb(120, 0, 0, 0)
            style = Paint.Style.FILL
        }

        private val borderPaint = Paint().apply {
            isAntiAlias = false
            color = Color.argb(225, 56, 189, 248) // Cyan tipis
            style = Paint.Style.FILL
        }

        fun setPaused(paused: Boolean) {
            borderPaint.color = if (paused) {
                Color.argb(210, 245, 158, 11) // Amber lembut saat dijeda
            } else {
                Color.argb(225, 56, 189, 248)
            }
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (width <= 0 || height <= 0) return

            val layout = OuterFrameGeometry.compute(
                cropLeft = targetRect.left,
                cropTop = targetRect.top,
                cropRight = targetRect.right,
                cropBottom = targetRect.bottom,
                viewportWidth = width,
                viewportHeight = height,
                strokePx = strokePx,
                gapPx = gapPx,
                shadowPx = 1,
            )

            // Garis kontras gelap hanya di sisi terluar (tidak pernah mendekati area crop)
            drawRectIfPresent(canvas, layout.leftOuterShadow, outerShadowPaint)
            drawRectIfPresent(canvas, layout.topOuterShadow, outerShadowPaint)
            drawRectIfPresent(canvas, layout.rightOuterShadow, outerShadowPaint)
            drawRectIfPresent(canvas, layout.bottomOuterShadow, outerShadowPaint)

            drawRectIfPresent(canvas, layout.leftBar, borderPaint)
            drawRectIfPresent(canvas, layout.topBar, borderPaint)
            drawRectIfPresent(canvas, layout.rightBar, borderPaint)
            drawRectIfPresent(canvas, layout.bottomBar, borderPaint)
        }

        private fun drawRectIfPresent(canvas: Canvas, rect: FrameRect?, paint: Paint) {
            if (rect == null) return
            canvas.drawRect(rect.left, rect.top, rect.right, rect.bottom, paint)
        }
    }
}
