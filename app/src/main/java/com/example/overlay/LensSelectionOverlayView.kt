package com.example.overlay

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R
import kotlin.math.abs

/**
 * Tampilan overlay seleksi area bergaya Google Lens:
 * - Gambar layar penuh beku tanpa bergeser.
 * - Area luar digelapkan secara halus.
 * - Empat sudut putih tebal melengkung dengan bayangan halus.
 * - Sudut dan sisi bisa ditarik, bagian tengah bisa digeser, atau geser satu jari di luar untuk membuat kotak baru.
 * - Menampilkan label ukuran piksel bitmap asli (mis. 360 × 400).
 * - Animasi halus saat muncul dan saat ditutup.
 */
@SuppressLint("ViewConstructor")
class LensSelectionOverlayView(
    context: Context,
    private var screenshot: Bitmap?,
    private val referenceWidth: Int = screenshot?.width ?: 0,
    private val referenceHeight: Int = screenshot?.height ?: 0,
    private val onSave: (viewRect: RectF, viewWidth: Int, viewHeight: Int, finishSaving: (Boolean) -> Unit) -> Unit,
    private val onExtractText: (viewRect: RectF, viewWidth: Int, viewHeight: Int, finishProcessing: () -> Unit) -> Unit,
    private val onStartLive: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int) -> Unit,
    private val onStartRecord: (cropRect: Rect, viewRect: RectF, viewWidth: Int, viewHeight: Int, sourceWidth: Int, sourceHeight: Int) -> Unit,
    private val onCancel: () -> Unit,
) : FrameLayout(context) {

    private enum class DragMode {
        NONE,
        CREATE,
        MOVE,
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        TOP,
        RIGHT,
        BOTTOM,
    }

    private val density = resources.displayMetrics.density
    private fun dp(value: Float): Float = value * density
    private fun dpInt(value: Float): Int = (value * density).toInt()

    // Konstanta visual bergaya Google Lens
    private val cornerRadius = dp(18f)
    private val cornerStrokeWidth = dp(5.5f)
    private val cornerArmLength = dp(28f)
    private val minSelectionSize = dp(48f)
    private val cornerTouchRadius = dp(30f)
    private val edgeTouchThickness = dp(22f)
    private val badgeHeight = dp(30f)
    private val badgeHorizontalPadding = dp(12f)
    private val barSafeMargin = dp(16f)

    // Safe insets agar tombol Simpan/Batal dan petunjuk tidak tertutup status bar / nav bar
    private var safeTop = dpInt(36f)
    private var safeBottom = dpInt(28f)
    private var safeLeft = 0
    private var safeRight = 0

    // State seleksi & interaksi
    private val selectionRect = RectF()
    private val fullScreenDestRect = Rect()
    private val scrimPath = Path().apply { fillType = Path.FillType.EVEN_ODD }
    private val badgeRect = RectF()
    private val bracketPath = Path()

    private var hasSelection = false
    private var dragMode = DragMode.NONE
    private var isSaving = false
    private var isClosing = false

    private var startTouchX = 0f
    private var startTouchY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f

    // Properti animasi
    private var entryProgress = 0f
    private var gridAlpha = 0f
    private var bracketPulseScale = 1f
    private var scrimAnimator: ValueAnimator? = null
    private var gridAnimator: ValueAnimator? = null

    // Paints
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG.inv() and 0)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(148, 7, 11, 20)
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(180, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(110, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val cornerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeWidth = cornerStrokeWidth + dp(3f)
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = cornerStrokeWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(215, 11, 18, 32)
        style = Paint.Style.FILL
    }
    private val badgeBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }
    private val monoTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE
    private val sansTypeface: Typeface =
        ResourcesCompat.getFont(context, R.font.plus_jakarta_sans) ?: Typeface.DEFAULT

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            12.5f,
            resources.displayMetrics,
        )
        typeface = monoTypeface
        textAlign = Paint.Align.CENTER
    }

    // Komponen UI mengambang (petunjuk + bar aksi Batal/Rekam/Live/Ambil Teks/Simpan)
    private val hintPill: TextView
    private val actionBar: HorizontalScrollView
    private val recordButton: TextView
    private val liveButton: TextView
    private val ocrButton: TextView
    private val saveButton: TextView
    private val cancelButton: TextView

    init {
        setWillNotDraw(false)
        visibility = View.VISIBLE
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true
        contentDescription = context.getString(R.string.cd_capture_overlay)

        hintPill = buildHintPill()
        actionBar = buildActionBar()
        cancelButton = actionBar.findViewWithTag(TAG_CANCEL_BTN)
        recordButton = actionBar.findViewWithTag(TAG_RECORD_BTN)
        liveButton = actionBar.findViewWithTag(TAG_LIVE_BTN)
        ocrButton = actionBar.findViewWithTag(TAG_OCR_BTN)
        saveButton = actionBar.findViewWithTag(TAG_SAVE_BTN)

        addView(hintPill)
        addView(actionBar)

        hintPill.alpha = 0f
        actionBar.alpha = 0f
        updateActionBarVisibility()
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val bars = insets.getInsetsIgnoringVisibility(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
        )
        safeTop = maxOf(bars.top, dpInt(16f))
        safeBottom = maxOf(bars.bottom, dpInt(16f))
        safeLeft = bars.left
        safeRight = bars.right
        positionHintPill()
        positionActionBar()
        return insets
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fullScreenDestRect.set(0, 0, w, h)
        positionHintPill()
        positionActionBar()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK && !isSaving) {
            onCancel()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Log.i(
            LOG_TAG,
            "LensSelectionOverlayView terpasang di window (${width}x${height}, ref=${referenceWidth}x${referenceHeight}, transparent=${screenshot == null})",
        )
    }

    override fun onDetachedFromWindow() {
        Log.i(LOG_TAG, "LensSelectionOverlayView dilepas dari window (isClosing=$isClosing)")
        super.onDetachedFromWindow()
    }

    fun playEnterAnimation() {
        scrimAnimator?.cancel()
        val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
        Log.d(LOG_TAG, "playEnterAnimation (animatorsEnabled=$animatorsEnabled)")
        if (!animatorsEnabled) {
            entryProgress = 1f
            hintPill.alpha = if (!hasSelection) 1f else 0f
            hintPill.translationY = 0f
            actionBar.alpha = 1f
            invalidate()
            return
        }
        scrimAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 280L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                entryProgress = anim.animatedValue as Float
                hintPill.alpha = if (!hasSelection) entryProgress else 0f
                hintPill.translationY = (1f - entryProgress) * dp(-10f)
                actionBar.alpha = entryProgress
                invalidate()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!isClosing) {
                            entryProgress = 1f
                            hintPill.alpha = if (!hasSelection) 1f else 0f
                            hintPill.translationY = 0f
                            actionBar.alpha = 1f
                            invalidate()
                        }
                    }
                },
            )
            start()
        }
    }

    fun playExitAnimation(onEnd: () -> Unit) {
        if (isClosing) return
        isClosing = true
        scrimAnimator?.cancel()
        gridAnimator?.cancel()

        if (!ValueAnimator.areAnimatorsEnabled()) {
            entryProgress = 0f
            hintPill.alpha = 0f
            actionBar.alpha = 0f
            invalidate()
            onEnd()
            return
        }

        val startProgress = entryProgress
        scrimAnimator = ValueAnimator.ofFloat(startProgress, 0f).apply {
            duration = 190L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                entryProgress = anim.animatedValue as Float
                hintPill.alpha = 0f
                actionBar.alpha = entryProgress
                invalidate()
            }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        onEnd()
                    }
                },
            )
            start()
        }
    }

    fun releaseResources() {
        scrimAnimator?.cancel()
        gridAnimator?.cancel()
        scrimAnimator = null
        gridAnimator = null
        screenshot = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // 1. Jika ada bitmap beku, gambar penuh tanpa scaling/shift; mode transparan biarkan layar berjalan terlihat
        val bmp = screenshot
        val isTransparentMode = bmp == null || bmp.isRecycled
        if (!isTransparentMode && bmp != null) {
            canvas.drawBitmap(bmp, null, fullScreenDestRect, bitmapPaint)
        }

        val maxScrimAlpha = if (isTransparentMode) 96 else 150
        val currentScrimAlpha = (maxScrimAlpha * entryProgress).toInt().coerceIn(0, 255)
        scrimPaint.color = Color.argb(currentScrimAlpha, 7, 11, 20)

        if (!hasSelection) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
            return
        }

        // 2. Area luar digelapkan dengan lubang rounded-rect bersih untuk area seleksi
        scrimPath.reset()
        scrimPath.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
        val r = effectiveCornerRadius()
        scrimPath.addRoundRect(selectionRect, r, r, Path.Direction.CCW)
        canvas.drawPath(scrimPath, scrimPaint)

        // 3. Grid tipis sepertiga saat sedang menarik/menggeser
        if (gridAlpha > 0.01f) {
            drawRuleOfThirdsGrid(canvas)
        }

        // 4. Garis tepi putih halus
        borderPaint.alpha = (165 * entryProgress).toInt().coerceIn(0, 255)
        canvas.drawRoundRect(selectionRect, r, r, borderPaint)

        // 5. Empat sudut putih tebal melengkung (gaya Google Lens)
        drawLensCorners(canvas, r)

        // 6. Badge ukuran piksel asli bitmap, mis. "360 × 400"
        drawDimensionBadge(canvas)
    }

    private fun drawRuleOfThirdsGrid(canvas: Canvas) {
        val alpha = (115 * gridAlpha * entryProgress).toInt().coerceIn(0, 255)
        gridPaint.alpha = alpha
        val left = selectionRect.left
        val top = selectionRect.top
        val w = selectionRect.width()
        val h = selectionRect.height()

        if (w < dp(80f) || h < dp(80f)) return

        canvas.save()
        val clipPath = Path().apply {
            val r = effectiveCornerRadius()
            addRoundRect(selectionRect, r, r, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)
        canvas.drawLine(left + w / 3f, top, left + w / 3f, top + h, gridPaint)
        canvas.drawLine(left + 2f * w / 3f, top, left + 2f * w / 3f, top + h, gridPaint)
        canvas.drawLine(left, top + h / 3f, left + w, top + h / 3f, gridPaint)
        canvas.drawLine(left, top + 2f * h / 3f, left + w, top + 2f * h / 3f, gridPaint)
        canvas.restore()
    }

    private fun drawLensCorners(canvas: Canvas, radius: Float) {
        val left = selectionRect.left
        val top = selectionRect.top
        val right = selectionRect.right
        val bottom = selectionRect.bottom

        val maxArmW = selectionRect.width() / 2f - dp(2f)
        val maxArmH = selectionRect.height() / 2f - dp(2f)
        val arm = minOf(cornerArmLength, maxOf(radius + dp(4f), minOf(maxArmW, maxArmH)))
        val r = minOf(radius, arm)
        val diameter = r * 2f

        val alpha = (255 * entryProgress).toInt().coerceIn(0, 255)
        cornerShadowPaint.alpha = (110 * entryProgress).toInt().coerceIn(0, 255)
        cornerPaint.alpha = alpha

        canvas.save()
        if (abs(bracketPulseScale - 1f) > 0.001f) {
            canvas.scale(
                bracketPulseScale,
                bracketPulseScale,
                selectionRect.centerX(),
                selectionRect.centerY(),
            )
        }

        // Top-Left
        bracketPath.reset()
        bracketPath.moveTo(left, top + arm)
        bracketPath.lineTo(left, top + r)
        bracketPath.arcTo(left, top, left + diameter, top + diameter, 180f, 90f, false)
        bracketPath.lineTo(left + arm, top)
        drawBracket(canvas)

        // Top-Right
        bracketPath.reset()
        bracketPath.moveTo(right - arm, top)
        bracketPath.lineTo(right - r, top)
        bracketPath.arcTo(right - diameter, top, right, top + diameter, 270f, 90f, false)
        bracketPath.lineTo(right, top + arm)
        drawBracket(canvas)

        // Bottom-Left
        bracketPath.reset()
        bracketPath.moveTo(left, bottom - arm)
        bracketPath.lineTo(left, bottom - r)
        bracketPath.arcTo(left, bottom - diameter, left + diameter, bottom, 180f, -90f, false)
        bracketPath.lineTo(left + arm, bottom)
        drawBracket(canvas)

        // Bottom-Right
        bracketPath.reset()
        bracketPath.moveTo(right - arm, bottom)
        bracketPath.lineTo(right - r, bottom)
        bracketPath.arcTo(right - diameter, bottom - diameter, right, bottom, 90f, -90f, false)
        bracketPath.lineTo(right, bottom - arm)
        drawBracket(canvas)

        canvas.restore()
    }

    private fun drawBracket(canvas: Canvas) {
        canvas.drawPath(bracketPath, cornerShadowPaint)
        canvas.drawPath(bracketPath, cornerPaint)
    }

    private fun resolveReferenceWidth(): Int {
        val bmp = screenshot
        return when {
            bmp != null && !bmp.isRecycled && bmp.width > 0 -> bmp.width
            referenceWidth > 0 -> referenceWidth
            else -> width
        }
    }

    private fun resolveReferenceHeight(): Int {
        val bmp = screenshot
        return when {
            bmp != null && !bmp.isRecycled && bmp.height > 0 -> bmp.height
            referenceHeight > 0 -> referenceHeight
            else -> height
        }
    }

    private fun drawDimensionBadge(canvas: Canvas) {
        val refW = resolveReferenceWidth()
        val refH = resolveReferenceHeight()
        if (refW <= 0 || refH <= 0 || width <= 0 || height <= 0) return

        val (pxW, pxH) = CoordinateMapper.calculateBitmapPixelSize(
            viewRect = selectionRect,
            viewWidth = width,
            viewHeight = height,
            bitmapWidth = refW,
            bitmapHeight = refH,
        )
        val label = "$pxW × $pxH"
        val textWidth = badgeTextPaint.measureText(label)
        val pillWidth = textWidth + badgeHorizontalPadding * 2f

        val centerX = selectionRect.centerX()
            .coerceIn(safeLeft + pillWidth / 2f + dp(8f), width - safeRight - pillWidth / 2f - dp(8f))

        val preferredTop = selectionRect.top - badgeHeight - dp(12f)
        val badgeTop = when {
            preferredTop >= safeTop + dp(6f) -> preferredTop
            selectionRect.top + dp(12f) + badgeHeight < selectionRect.bottom - dp(12f) ->
                selectionRect.top + dp(12f)
            else -> (selectionRect.bottom + dp(12f))
                .coerceAtMost(height - safeBottom - badgeHeight - dp(72f))
        }

        badgeRect.set(
            centerX - pillWidth / 2f,
            badgeTop,
            centerX + pillWidth / 2f,
            badgeTop + badgeHeight,
        )

        badgeBgPaint.alpha = (218 * entryProgress).toInt().coerceIn(0, 255)
        badgeBorderPaint.alpha = (100 * entryProgress).toInt().coerceIn(0, 255)
        badgeTextPaint.alpha = (255 * entryProgress).toInt().coerceIn(0, 255)

        val pillRadius = badgeHeight / 2f
        canvas.drawRoundRect(badgeRect, pillRadius, pillRadius, badgeBgPaint)
        canvas.drawRoundRect(badgeRect, pillRadius, pillRadius, badgeBorderPaint)

        val fm = badgeTextPaint.fontMetrics
        val baseline = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, badgeRect.centerX(), baseline, badgeTextPaint)
    }

    private fun effectiveCornerRadius(): Float {
        return minOf(
            cornerRadius,
            selectionRect.width() / 2f,
            selectionRect.height() / 2f,
        ).coerceAtLeast(0f)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isSaving || isClosing) return true

        val x = event.x.coerceIn(0f, width.toFloat())
        val y = event.y.coerceIn(0f, height.toFloat())

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startTouchX = x
                startTouchY = y
                lastTouchX = x
                lastTouchY = y

                dragMode = if (hasSelection) {
                    detectDragMode(x, y)
                } else {
                    DragMode.CREATE
                }

                if (dragMode == DragMode.CREATE) {
                    hasSelection = true
                    selectionRect.set(x, y, x, y)
                    hideHintPill()
                }
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                animateGrid(visible = true)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastTouchX
                val dy = y - lastTouchY
                applyDrag(x, y, dx, dy)
                lastTouchX = x
                lastTouchY = y
                updateActionBarVisibility()
                positionActionBar()
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                normalizeSelection()
                if (dragMode == DragMode.CREATE &&
                    (selectionRect.width() < dp(16f) || selectionRect.height() < dp(16f))
                ) {
                    // Sentuhan terlalu pendek tanpa geseran -> reset agar pengguna bisa mengulang
                    hasSelection = false
                    showHintPill()
                } else {
                    enforceMinimumSize()
                    playBracketSnapFeedback()
                }
                dragMode = DragMode.NONE
                animateGrid(visible = false)
                updateActionBarVisibility()
                positionActionBar()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun detectDragMode(x: Float, y: Float): DragMode {
        val left = selectionRect.left
        val top = selectionRect.top
        val right = selectionRect.right
        val bottom = selectionRect.bottom

        // Prioritas sudut terlebih dahulu
        if (isNear(x, left, cornerTouchRadius) && isNear(y, top, cornerTouchRadius)) {
            return DragMode.TOP_LEFT
        }
        if (isNear(x, right, cornerTouchRadius) && isNear(y, top, cornerTouchRadius)) {
            return DragMode.TOP_RIGHT
        }
        if (isNear(x, left, cornerTouchRadius) && isNear(y, bottom, cornerTouchRadius)) {
            return DragMode.BOTTOM_LEFT
        }
        if (isNear(x, right, cornerTouchRadius) && isNear(y, bottom, cornerTouchRadius)) {
            return DragMode.BOTTOM_RIGHT
        }

        // Lalu sisi kotak
        val withinY = y >= top - edgeTouchThickness && y <= bottom + edgeTouchThickness
        val withinX = x >= left - edgeTouchThickness && x <= right + edgeTouchThickness

        if (isNear(x, left, edgeTouchThickness) && withinY) return DragMode.LEFT
        if (isNear(x, right, edgeTouchThickness) && withinY) return DragMode.RIGHT
        if (isNear(y, top, edgeTouchThickness) && withinX) return DragMode.TOP
        if (isNear(y, bottom, edgeTouchThickness) && withinX) return DragMode.BOTTOM

        // Bagian tengah untuk menggeser
        if (selectionRect.contains(x, y)) {
            return DragMode.MOVE
        }

        // Di luar kotak -> buat kotak baru
        return DragMode.CREATE
    }

    private fun applyDrag(x: Float, y: Float, dx: Float, dy: Float) {
        val maxW = width.toFloat()
        val maxH = height.toFloat()

        when (dragMode) {
            DragMode.CREATE -> {
                selectionRect.set(
                    minOf(startTouchX, x),
                    minOf(startTouchY, y),
                    maxOf(startTouchX, x),
                    maxOf(startTouchY, y),
                )
            }

            DragMode.MOVE -> {
                val rectW = selectionRect.width()
                val rectH = selectionRect.height()
                val newLeft = (selectionRect.left + dx).coerceIn(0f, (maxW - rectW).coerceAtLeast(0f))
                val newTop = (selectionRect.top + dy).coerceIn(0f, (maxH - rectH).coerceAtLeast(0f))
                selectionRect.offsetTo(newLeft, newTop)
            }

            DragMode.TOP_LEFT -> {
                selectionRect.left = x.coerceIn(0f, selectionRect.right - minSelectionSize)
                selectionRect.top = y.coerceIn(0f, selectionRect.bottom - minSelectionSize)
            }

            DragMode.TOP_RIGHT -> {
                selectionRect.right = x.coerceIn(selectionRect.left + minSelectionSize, maxW)
                selectionRect.top = y.coerceIn(0f, selectionRect.bottom - minSelectionSize)
            }

            DragMode.BOTTOM_LEFT -> {
                selectionRect.left = x.coerceIn(0f, selectionRect.right - minSelectionSize)
                selectionRect.bottom = y.coerceIn(selectionRect.top + minSelectionSize, maxH)
            }

            DragMode.BOTTOM_RIGHT -> {
                selectionRect.right = x.coerceIn(selectionRect.left + minSelectionSize, maxW)
                selectionRect.bottom = y.coerceIn(selectionRect.top + minSelectionSize, maxH)
            }

            DragMode.LEFT -> {
                selectionRect.left = x.coerceIn(0f, selectionRect.right - minSelectionSize)
            }

            DragMode.RIGHT -> {
                selectionRect.right = x.coerceIn(selectionRect.left + minSelectionSize, maxW)
            }

            DragMode.TOP -> {
                selectionRect.top = y.coerceIn(0f, selectionRect.bottom - minSelectionSize)
            }

            DragMode.BOTTOM -> {
                selectionRect.bottom = y.coerceIn(selectionRect.top + minSelectionSize, maxH)
            }

            DragMode.NONE -> Unit
        }
    }

    private fun normalizeSelection() {
        val l = minOf(selectionRect.left, selectionRect.right).coerceIn(0f, width.toFloat())
        val t = minOf(selectionRect.top, selectionRect.bottom).coerceIn(0f, height.toFloat())
        val r = maxOf(selectionRect.left, selectionRect.right).coerceIn(0f, width.toFloat())
        val b = maxOf(selectionRect.top, selectionRect.bottom).coerceIn(0f, height.toFloat())
        selectionRect.set(l, t, r, b)
    }

    private fun enforceMinimumSize() {
        if (!hasSelection) return
        val maxW = width.toFloat()
        val maxH = height.toFloat()

        if (selectionRect.width() < minSelectionSize) {
            val cx = selectionRect.centerX()
            val half = minSelectionSize / 2f
            val newLeft = (cx - half).coerceIn(0f, (maxW - minSelectionSize).coerceAtLeast(0f))
            selectionRect.left = newLeft
            selectionRect.right = (newLeft + minSelectionSize).coerceAtMost(maxW)
        }
        if (selectionRect.height() < minSelectionSize) {
            val cy = selectionRect.centerY()
            val half = minSelectionSize / 2f
            val newTop = (cy - half).coerceIn(0f, (maxH - minSelectionSize).coerceAtLeast(0f))
            selectionRect.top = newTop
            selectionRect.bottom = (newTop + minSelectionSize).coerceAtMost(maxH)
        }
    }

    private fun playBracketSnapFeedback() {
        ValueAnimator.ofFloat(1.035f, 1f).apply {
            duration = 220L
            interpolator = OvershootInterpolator(2.2f)
            addUpdateListener {
                bracketPulseScale = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateGrid(visible: Boolean) {
        gridAnimator?.cancel()
        val target = if (visible) 1f else 0f
        gridAnimator = ValueAnimator.ofFloat(gridAlpha, target).apply {
            duration = if (visible) 140L else 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                gridAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun hideHintPill() {
        hintPill.animate()
            .alpha(0f)
            .translationY(dp(-8f))
            .setDuration(150L)
            .start()
    }

    private fun showHintPill() {
        hintPill.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(180L)
            .start()
    }

    private fun isNear(a: Float, b: Float, threshold: Float): Boolean = abs(a - b) <= threshold

    private fun buildHintPill(): TextView {
        return TextView(context).apply {
            text = context.getString(R.string.overlay_hint_drag)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = sansTypeface
            gravity = Gravity.CENTER
            setPadding(dpInt(18f), dpInt(10f), dpInt(18f), dpInt(10f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(210, 15, 23, 42))
                setStroke(dpInt(1f), Color.argb(85, 255, 255, 255))
            }
            elevation = dp(6f)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            }
        }
    }

    private fun buildActionBar(): HorizontalScrollView {
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                marginStart = dpInt(8f)
                marginEnd = dpInt(8f)
            }
        }

        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpInt(6f), dpInt(6f), dpInt(6f), dpInt(6f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(232, 11, 18, 32))
                setStroke(dpInt(1f), Color.argb(95, 255, 255, 255))
            }
            elevation = dp(10f)
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }

        val cancel = TextView(context).apply {
            tag = TAG_CANCEL_BTN
            text = context.getString(R.string.overlay_action_cancel)
            setTextColor(Color.argb(235, 241, 245, 249))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(60f)
            setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(36, 255, 255, 255))
            }
            setOnClickListener {
                if (!isSaving) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onCancel()
                }
            }
        }

        val live = TextView(context).apply {
            tag = TAG_LIVE_BTN
            text = context.getString(R.string.overlay_action_live)
            setTextColor(Color.rgb(167, 243, 208))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(64f)
            setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(54, 16, 185, 129))
                setStroke(dpInt(1f), Color.argb(150, 16, 185, 129))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dpInt(5f)
            }
            setOnClickListener {
                triggerLive()
            }
        }

        val ocr = TextView(context).apply {
            tag = TAG_OCR_BTN
            text = context.getString(R.string.overlay_action_ocr)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(82f)
            setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(54, 56, 189, 248))
                setStroke(dpInt(1f), Color.argb(140, 56, 189, 248))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dpInt(5f)
            }
            setOnClickListener {
                triggerOcr()
            }
        }

        val save = TextView(context).apply {
            tag = TAG_SAVE_BTN
            text = context.getString(R.string.overlay_action_save)
            setTextColor(Color.rgb(7, 17, 29))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(68f)
            setPadding(dpInt(14f), dpInt(8f), dpInt(14f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.rgb(56, 189, 248)) // Bright cyan accent (#38BDF8)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dpInt(5f)
            }
            setOnClickListener {
                triggerSave()
            }
        }

        val record = TextView(context).apply {
            tag = TAG_RECORD_BTN
            text = context.getString(R.string.overlay_action_record)
            setTextColor(Color.rgb(254, 202, 202))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(sansTypeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            minHeight = dpInt(48f)
            minWidth = dpInt(64f)
            setPadding(dpInt(12f), dpInt(8f), dpInt(12f), dpInt(8f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(999f)
                setColor(Color.argb(56, 239, 68, 68))
                setStroke(dpInt(1f), Color.argb(160, 239, 68, 68))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dpInt(5f)
            }
            setOnClickListener {
                triggerRecord()
            }
        }

        bar.addView(cancel)
        bar.addView(record)
        bar.addView(live)
        bar.addView(ocr)
        bar.addView(save)
        scroll.addView(bar)
        return scroll
    }

    private fun triggerSave() {
        if (isSaving || !hasSelection) return
        val refW = resolveReferenceWidth()
        val refH = resolveReferenceHeight()
        if (refW <= 0 || refH <= 0 || width <= 0 || height <= 0) return

        val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = selectionRect,
            viewWidth = width,
            viewHeight = height,
            bitmapWidth = refW,
            bitmapHeight = refH,
        )
        if (cropRect.width() < 2 || cropRect.height() < 2) {
            return
        }

        isSaving = true
        saveButton.isEnabled = false
        recordButton.isEnabled = false
        liveButton.isEnabled = false
        ocrButton.isEnabled = false
        cancelButton.isEnabled = false
        saveButton.text = context.getString(R.string.overlay_saving)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)

        onSave(RectF(selectionRect), width, height) {
            isSaving = false
        }
    }

    private fun triggerRecord() {
        if (isSaving || !hasSelection) return
        val refW = resolveReferenceWidth()
        val refH = resolveReferenceHeight()
        if (refW <= 0 || refH <= 0 || width <= 0 || height <= 0) return

        val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = selectionRect,
            viewWidth = width,
            viewHeight = height,
            bitmapWidth = refW,
            bitmapHeight = refH,
        )
        if (cropRect.width() < 16 || cropRect.height() < 16) {
            return
        }

        isSaving = true
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        onStartRecord(cropRect, RectF(selectionRect), width, height, refW, refH)
    }

    private fun triggerLive() {
        if (isSaving || !hasSelection) return
        val refW = resolveReferenceWidth()
        val refH = resolveReferenceHeight()
        if (refW <= 0 || refH <= 0 || width <= 0 || height <= 0) return

        val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = selectionRect,
            viewWidth = width,
            viewHeight = height,
            bitmapWidth = refW,
            bitmapHeight = refH,
        )
        if (cropRect.width() < 2 || cropRect.height() < 2) {
            return
        }

        isSaving = true
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        onStartLive(cropRect, RectF(selectionRect), width, height)
    }

    private fun triggerOcr() {
        if (isSaving || !hasSelection) return
        val refW = resolveReferenceWidth()
        val refH = resolveReferenceHeight()
        if (refW <= 0 || refH <= 0 || width <= 0 || height <= 0) return

        val cropRect = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = selectionRect,
            viewWidth = width,
            viewHeight = height,
            bitmapWidth = refW,
            bitmapHeight = refH,
        )
        if (cropRect.width() < 2 || cropRect.height() < 2) {
            return
        }

        isSaving = true
        saveButton.isEnabled = false
        recordButton.isEnabled = false
        liveButton.isEnabled = false
        ocrButton.isEnabled = false
        cancelButton.isEnabled = false
        ocrButton.text = context.getString(R.string.overlay_processing_ocr)
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)

        onExtractText(RectF(selectionRect), width, height) {
            isSaving = false
        }
    }

    private fun updateActionBarVisibility() {
        val showActions = hasSelection && selectionRect.width() >= dp(16f) && selectionRect.height() >= dp(16f)
        recordButton.visibility = if (showActions) View.VISIBLE else View.GONE
        liveButton.visibility = if (showActions) View.VISIBLE else View.GONE
        ocrButton.visibility = if (showActions) View.VISIBLE else View.GONE
        saveButton.visibility = if (showActions) View.VISIBLE else View.GONE
    }

    private fun positionHintPill() {
        val lp = hintPill.layoutParams as LayoutParams
        lp.topMargin = safeTop + dpInt(20f)
        hintPill.layoutParams = lp
    }

    private fun positionActionBar() {
        val lp = actionBar.layoutParams as LayoutParams
        val maxBottomMargin = safeBottom + dpInt(16f)

        val preferredMargin = if (!hasSelection || height <= 0) {
            maxBottomMargin
        } else {
            // Tempatkan bar aksi di bawah kotak jika ada ruang, atau tetap di margin aman bawah
            val spaceBelow = height - selectionRect.bottom
            val barApproxHeight = dp(60f)
            if (spaceBelow > barApproxHeight + safeBottom + barSafeMargin) {
                (height - selectionRect.bottom - barApproxHeight - dp(16f)).toInt()
                    .coerceAtLeast(maxBottomMargin)
            } else {
                maxBottomMargin
            }
        }
        if (lp.bottomMargin != preferredMargin) {
            lp.bottomMargin = preferredMargin
            actionBar.layoutParams = lp
        }
    }

    companion object {
        private const val LOG_TAG = "TangkapAreaFlow"
        private const val TAG_CANCEL_BTN = "btn_cancel"
        private const val TAG_RECORD_BTN = "btn_record"
        private const val TAG_LIVE_BTN = "btn_live"
        private const val TAG_OCR_BTN = "btn_ocr"
        private const val TAG_SAVE_BTN = "btn_save"
    }
}
