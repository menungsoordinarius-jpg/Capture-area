package com.example.record

import android.graphics.RectF
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Perhitungan murni ukuran video keluaran agar:
 * - Selalu genap dan mematuhi alignment serta batas dukungan encoder H.264.
 * - Tidak pernah memperbesar (upscale) melebihi dimensi area yang diseleksi.
 * - Mendeteksi apakah area seleksi memenuhi layar atau tidak menyisakan ruang untuk tombol Stop.
 */
object VideoSizeCalculator {

    private const val FULL_SCREEN_COVERAGE_THRESHOLD = 0.90f

    fun lcm(a: Int, b: Int): Int {
        val safeA = a.coerceAtLeast(1)
        val safeB = b.coerceAtLeast(1)
        return (safeA / gcd(safeA, safeB)) * safeB
    }

    private fun gcd(a: Int, b: Int): Int {
        var x = a
        var y = b
        while (y != 0) {
            val t = x % y
            x = y
            y = t
        }
        return x.coerceAtLeast(1)
    }

    fun roundDownToAlignment(value: Int, alignment: Int): Int {
        val step = lcm(alignment, 2)
        if (value <= 0) return step
        return ((value / step) * step).coerceAtLeast(step)
    }

    fun roundUpToAlignment(value: Int, alignment: Int): Int {
        val step = lcm(alignment, 2)
        if (value <= 0) return step
        return (((value + step - 1) / step) * step).coerceAtLeast(step)
    }

    /**
     * Menghitung ukuran video target dari ukuran crop tanpa memperbesar.
     * Bila ukuran crop melebihi batas encoder, ukuran diskalakan turun secara proporsional.
     */
    fun computeTargetVideoSize(
        cropWidth: Int,
        cropHeight: Int,
        minSupportedWidth: Int,
        maxSupportedWidth: Int,
        minSupportedHeight: Int,
        maxSupportedHeight: Int,
        widthAlignment: Int = 2,
        heightAlignment: Int = 2,
    ): Pair<Int, Int> {
        val safeCropW = cropWidth.coerceAtLeast(2)
        val safeCropH = cropHeight.coerceAtLeast(2)
        val alignW = lcm(widthAlignment, 2)
        val alignH = lcm(heightAlignment, 2)

        val maxW = maxSupportedWidth.coerceAtLeast(alignW)
        val maxH = maxSupportedHeight.coerceAtLeast(alignH)

        // Hanya perkecil bila melebihi batas atas encoder (jangan pernah perbesar)
        val scaleDown = min(
            1f,
            min(maxW.toFloat() / safeCropW.toFloat(), maxH.toFloat() / safeCropH.toFloat()),
        )

        val scaledW = (safeCropW * scaleDown).roundToInt().coerceAtLeast(2)
        val scaledH = (safeCropH * scaleDown).roundToInt().coerceAtLeast(2)

        var targetW = roundDownToAlignment(scaledW, alignW)
        var targetH = roundDownToAlignment(scaledH, alignH)

        // Pastikan tetap tidak melebihi batas atas encoder setelah alignment
        if (targetW > maxW) targetW = roundDownToAlignment(maxW, alignW)
        if (targetH > maxH) targetH = roundDownToAlignment(maxH, alignH)

        // Pastikan tidak lebih kecil dari minimum absolut encoder (mis. 16/64 px) jika crop memang terlalu kecil
        val minW = roundUpToAlignment(minSupportedWidth.coerceAtLeast(2), alignW)
        val minH = roundUpToAlignment(minSupportedHeight.coerceAtLeast(2), alignH)
        if (targetW < minW) targetW = minW.coerceAtMost(maxW)
        if (targetH < minH) targetH = minH.coerceAtMost(maxH)

        // Jamin nilai akhir genap
        targetW = (targetW and 1.inv()).coerceAtLeast(2)
        targetH = (targetH and 1.inv()).coerceAtLeast(2)
        return targetW to targetH
    }

    /**
     * Menghitung bitrate H.264 yang tajam untuk teks & UI namun tetap hemat ukuran file.
     */
    fun computeVideoBitrate(width: Int, height: Int): Int {
        val pixels = width.toLong() * height.toLong()
        return (pixels * 5L).coerceIn(1_500_000L, 8_000_000L).toInt()
    }

    /**
     * Menentukan apakah area seleksi memenuhi layar sehingga tombol Stop mengambang
     * harus disembunyikan dan pengguna memakai tombol Stop di notifikasi.
     */
    fun shouldHideFloatingControls(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        viewWidth: Int,
        viewHeight: Int,
        safeTop: Float,
        safeBottom: Float,
        requiredPillHeight: Float,
        gap: Float,
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return true
        val selW = (right - left).coerceAtLeast(0f)
        val selH = (bottom - top).coerceAtLeast(0f)
        val coversAlmostAllScreen =
            selW >= viewWidth * FULL_SCREEN_COVERAGE_THRESHOLD &&
                selH >= viewHeight * FULL_SCREEN_COVERAGE_THRESHOLD
        if (coversAlmostAllScreen) return true

        val spaceAbove = top - safeTop - gap
        val spaceBelow = (viewHeight - safeBottom) - bottom - gap
        return spaceAbove < requiredPillHeight && spaceBelow < requiredPillHeight
    }

    fun shouldHideFloatingControls(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        safeTop: Float,
        safeBottom: Float,
        requiredPillHeight: Float,
        gap: Float,
    ): Boolean = shouldHideFloatingControls(
        left = viewRect.left,
        top = viewRect.top,
        right = viewRect.right,
        bottom = viewRect.bottom,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
        safeTop = safeTop,
        safeBottom = safeBottom,
        requiredPillHeight = requiredPillHeight,
        gap = gap,
    )

    fun formatDuration(elapsedMs: Long): String {
        val totalSeconds = (elapsedMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }
}
