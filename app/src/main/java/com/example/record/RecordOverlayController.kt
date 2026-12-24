package com.example.record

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
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.overlay.FrameRect
import com.example.overlay.OuterFrameGeometry
import kotlin.math.roundToInt

/**
 * Mengelola overlay TYPE_ACCESSIBILITY_OVERLAY selama hitung mundur dan perekaman layar:
 * 1. Bingkai tipis merah yang digambar di LUAR area rekaman (tembus sentuhan).
 * 2. Lencana hitung mundur 3-2-1 sebelum perekaman dimulai (dihapus sebelum frame direkam).
 * 3. Tombol Stop & durasi di luar area rekaman (disembunyikan otomatis jika area memenuhi layar).
 */
class RecordOverlayController(
    private val service: AccessibilityService,
) {

    private val windowManager = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = service.resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun dpInt(value: Float): Int = (value * density).toInt()

    private val sansTypeface: Typeface =
        ResourcesCompat.getFont(service, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT
    private val monoTypeface: Typeface =
        ResourcesCompat.getFont(service, R.font.jetbrains_mono) ?: Typeface.MONOSPACE

    private var frameView: RecordFrameView? = null
    private var countdownView: TextView? = null
    private var controlBar: LinearLayout? = null
    private var durationText: TextView? = null

    private var targetViewRect = RectF()
    private var screenWidth = 0
    private var screenHeight = 0
    private var safeTop = dpInt(32f)
    private var safeBottom = dpInt(24f)

    fun showCountdown(
        selectionViewRect: RectF,
        viewportWidth: Int,
        viewportHeight: Int,
        secondsLeft: Int,
    ) {
        updateMetrics(selectionViewRect, viewportWidth, viewportHeight)
        ensureFrameVisible()

        val current = countdownView
        if (current == null) {
            val badge = TextView(service).apply {
                text = secondsLeft.toString()
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 36f)
                typeface = Typeface.create(sansTypeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(215, 15, 23, 42))
                    setStroke(dpInt(2f), Color.argb(220, 239, 68, 68))
                }
                elevation = dp(10f)
            }
            val sizePx = dpInt(84f)
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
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
                x = (targetViewRect.centerX() - sizePx / 2f).toInt()
                    .coerceIn(dpInt(12f), (screenWidth - sizePx - dpInt(12f)).coerceAtLeast(dpInt(12f)))
                y = (targetViewRect.centerY() - sizePx / 2f).toInt()
                    .coerceIn(safeTop, (screenHeight - safeBottom - sizePx).coerceAtLeast(safeTop))
            }
            runCatching {
                windowManager.addView(badge, params)
                countdownView = badge
            }
        } else {
            current.text = secondsLeft.toString()
            current.scaleX = 0.85f
            current.scaleY = 0.85f
            current.animate().scaleX(1f).scaleY(1f).setDuration(180L).start()
        }
    }

    fun showRecordingControls(
        selectionViewRect: RectF,
        viewportWidth: Int,
        viewportHeight: Int,
        onStopRequested: () -> Unit,
    ) {
        removeCountdownView()
        removeControlBar()
        updateMetrics(selectionViewRect, viewportWidth, viewportHeight)
        ensureFrameVisible()

        val pillHeightEstimate = dp(58f)
        val gap = dp(10f)
        val hideFloating = VideoSizeCalculator.shouldHideFloatingControls(
            viewRect = targetViewRect,
            viewWidth = screenWidth,
            viewHeight = screenHeight,
            safeTop = safeTop.toFloat(),
            safeBottom = safeBottom.toFloat(),
            requiredPillHeight = pillHeightEstimate,
            gap = gap,
        )
        if (hideFloating) {
            // Area memenuhi layar atau tidak ada ruang di luar -> pakai notifikasi Stop
            return
        }

        val bar = buildControlBar(onStopRequested)
        val params = buildControlLayoutParams(bar, gap.toInt())
        runCatching {
            windowManager.addView(bar, params)
            controlBar = bar
        }
    }

    fun updateDuration(formatted: String) {
        durationText?.text = formatted
    }

    fun dismiss() {
        removeCountdownView()
        removeControlBar()
        frameView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        frameView = null
    }

    private fun updateMetrics(
        selectionViewRect: RectF,
        viewportWidth: Int,
        viewportHeight: Int,
    ) {
        targetViewRect = RectF(selectionViewRect)
        screenWidth = if (viewportWidth > 0) viewportWidth else service.resources.displayMetrics.widthPixels
        screenHeight = if (viewportHeight > 0) viewportHeight else service.resources.displayMetrics.heightPixels

        val metricsInsets = windowManager.currentWindowMetrics.windowInsets
            .getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
        safeTop = maxOf(metricsInsets.top, dpInt(12f))
        safeBottom = maxOf(metricsInsets.bottom, dpInt(12f))
    }

    private fun ensureFrameVisible() {
        if (frameView != null) return
        val frame = RecordFrameView(service, targetViewRect)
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
        runCatching {
            windowManager.addView(frame, frameParams)
            frameView = frame
        }
    }

    private fun removeCountdownView() {
        countdownView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        countdownView = null
    }

    private fun removeControlBar() {
        controlBar?.let { runCatching { windowManager.removeViewImmediate(it) } }
        controlBar = null
        durationText = null
    }

    private fun buildControlBar(onStopRequested: () -> Unit): LinearLayout {
        val bar = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpInt(12f), dpInt(4f), dpInt(4f), dpInt(4f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(228, 11, 18, 32))
                setStroke(dpInt(1f), Color.argb(95, 255, 255, 255))
            }
            elevation = dp(8f)
        }

        val dot = View(service).apply {
            val dotSize = dpInt(9f)
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                marginEnd = dpInt(8f)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.rgb(239, 68, 68))
            }
        }

        val timer = TextView(service).apply {
            text = "00:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = monoTypeface
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dpInt(10f), 0)
        }
        durationText = timer

        val stopBtn = TextView(service).apply {
            text = service.getString(R.string.record_action_stop)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(64f)
            setPadding(dpInt(14f), dpInt(6f), dpInt(14f), dpInt(6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.rgb(220, 38, 38))
            }
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                onStopRequested()
            }
        }

        bar.addView(dot)
        bar.addView(timer)
        bar.addView(stopBtn)
        return bar
    }

    private fun buildControlLayoutParams(
        controls: LinearLayout,
        gapPx: Int,
    ): WindowManager.LayoutParams {
        val spec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        controls.measure(spec, spec)
        val barW = controls.measuredWidth.coerceAtLeast(dpInt(148f))
        val barH = controls.measuredHeight.coerceAtLeast(dpInt(56f))

        val spaceAbove = targetViewRect.top - safeTop - gapPx
        val spaceBelow = (screenHeight - safeBottom) - targetViewRect.bottom - gapPx

        val yPos = if (spaceAbove >= barH) {
            (targetViewRect.top - gapPx - barH).toInt()
        } else {
            (targetViewRect.bottom + gapPx).toInt()
                .coerceAtMost((screenHeight - safeBottom - barH).coerceAtLeast(safeTop))
        }
        val xPos = (targetViewRect.centerX() - barW / 2f).toInt()
            .coerceIn(dpInt(12f), (screenWidth - barW - dpInt(12f)).coerceAtLeast(dpInt(12f)))

        // Hindari menumpuk ke dalam area bila spaceBelow kebetulan sempit
        if (spaceAbove < barH && spaceBelow < barH) {
            // Tidak seharusnya tercapai karena sudah disaring oleh shouldHideFloatingControls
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
     * Bingkai merah tipis bersudut siku yang seluruh pikselnya digambar DI LUAR area crop
     * dengan jarak minimal 2 px agar tidak ikut terekam. Sisi yang menempel di tepi layar disembunyikan.
     */
    private class RecordFrameView(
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
            color = Color.argb(230, 239, 68, 68)
            style = Paint.Style.FILL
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
