package com.example.overlay

import kotlin.math.ceil
import kotlin.math.floor

data class FrameRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class OuterFrameLayout(
    val showLeft: Boolean,
    val showTop: Boolean,
    val showRight: Boolean,
    val showBottom: Boolean,
    val leftBar: FrameRect?,
    val topBar: FrameRect?,
    val rightBar: FrameRect?,
    val bottomBar: FrameRect?,
    val leftOuterShadow: FrameRect?,
    val topOuterShadow: FrameRect?,
    val rightOuterShadow: FrameRect?,
    val bottomOuterShadow: FrameRect?,
)

/**
 * Menghitung geometri bingkai garis tipis bersudut siku yang seluruh pikselnya
 * berada DI LUAR area crop dengan jarak minimal [MIN_GAP_PX] (2 px).
 * Sisi yang menempel di tepi layar (atau tidak memiliki cukup ruang) otomatis disembunyikan.
 */
object OuterFrameGeometry {

    const val MIN_GAP_PX = 2
    const val DEFAULT_EDGE_TOLERANCE_PX = 1.5f

    fun compute(
        cropLeft: Float,
        cropTop: Float,
        cropRight: Float,
        cropBottom: Float,
        viewportWidth: Int,
        viewportHeight: Int,
        strokePx: Int,
        gapPx: Int,
        shadowPx: Int = 1,
        edgeTolerancePx: Float = DEFAULT_EDGE_TOLERANCE_PX,
    ): OuterFrameLayout {
        val safeStroke = strokePx.coerceAtLeast(1)
        val safeGap = gapPx.coerceAtLeast(MIN_GAP_PX)
        val safeShadow = shadowPx.coerceAtLeast(0)

        // Bulatkan keluar agar tidak ada piksel garis yang masuk ke area crop walau koordinat pecahan
        val cLeft = floor(cropLeft.toDouble()).toInt().coerceIn(0, viewportWidth)
        val cTop = floor(cropTop.toDouble()).toInt().coerceIn(0, viewportHeight)
        val cRight = ceil(cropRight.toDouble()).toInt().coerceIn(0, viewportWidth)
        val cBottom = ceil(cropBottom.toDouble()).toInt().coerceIn(0, viewportHeight)

        val leftBarRight = cLeft - safeGap
        val leftBarLeft = leftBarRight - safeStroke
        val showLeft = cropLeft > edgeTolerancePx &&
            leftBarLeft >= 0 &&
            (cLeft - leftBarRight) >= MIN_GAP_PX

        val topBarBottom = cTop - safeGap
        val topBarTop = topBarBottom - safeStroke
        val showTop = cropTop > edgeTolerancePx &&
            topBarTop >= 0 &&
            (cTop - topBarBottom) >= MIN_GAP_PX

        val rightBarLeft = cRight + safeGap
        val rightBarRight = rightBarLeft + safeStroke
        val showRight = cropRight < viewportWidth - edgeTolerancePx &&
            rightBarRight <= viewportWidth &&
            (rightBarLeft - cRight) >= MIN_GAP_PX

        val bottomBarTop = cBottom + safeGap
        val bottomBarBottom = bottomBarTop + safeStroke
        val showBottom = cropBottom < viewportHeight - edgeTolerancePx &&
            bottomBarBottom <= viewportHeight &&
            (bottomBarTop - cBottom) >= MIN_GAP_PX

        // Rentang horizontal untuk garis atas/bawah: sambung tepat di sudut siku jika sisi samping terlihat
        val hLeft = if (showLeft) leftBarLeft else cLeft
        val hRight = if (showRight) rightBarRight else cRight

        // Rentang vertikal untuk garis kiri/kanan: sambung tepat di sudut siku jika sisi atas/bawah terlihat
        val vTop = if (showTop) topBarTop else cTop
        val vBottom = if (showBottom) bottomBarBottom else cBottom

        val leftBar = if (showLeft) {
            FrameRect(leftBarLeft.toFloat(), vTop.toFloat(), leftBarRight.toFloat(), vBottom.toFloat())
        } else {
            null
        }
        val topBar = if (showTop) {
            FrameRect(hLeft.toFloat(), topBarTop.toFloat(), hRight.toFloat(), topBarBottom.toFloat())
        } else {
            null
        }
        val rightBar = if (showRight) {
            FrameRect(rightBarLeft.toFloat(), vTop.toFloat(), rightBarRight.toFloat(), vBottom.toFloat())
        } else {
            null
        }
        val bottomBar = if (showBottom) {
            FrameRect(hLeft.toFloat(), bottomBarTop.toFloat(), hRight.toFloat(), bottomBarBottom.toFloat())
        } else {
            null
        }

        // Garis kontras gelap opsional hanya di sisi TERLUAR bingkai (tidak pernah ke arah area crop)
        val leftShadowLeft = leftBarLeft - safeShadow
        val leftOuterShadow = if (showLeft && safeShadow > 0 && leftShadowLeft >= 0) {
            val sTop = if (showTop && topBarTop - safeShadow >= 0) topBarTop - safeShadow else vTop
            val sBottom = if (showBottom && bottomBarBottom + safeShadow <= viewportHeight) bottomBarBottom + safeShadow else vBottom
            FrameRect(leftShadowLeft.toFloat(), sTop.toFloat(), leftBarLeft.toFloat(), sBottom.toFloat())
        } else {
            null
        }

        val topShadowTop = topBarTop - safeShadow
        val topOuterShadow = if (showTop && safeShadow > 0 && topShadowTop >= 0) {
            val sLeft = if (showLeft && leftBarLeft - safeShadow >= 0) leftBarLeft - safeShadow else hLeft
            val sRight = if (showRight && rightBarRight + safeShadow <= viewportWidth) rightBarRight + safeShadow else hRight
            FrameRect(sLeft.toFloat(), topShadowTop.toFloat(), sRight.toFloat(), topBarTop.toFloat())
        } else {
            null
        }

        val rightShadowRight = rightBarRight + safeShadow
        val rightOuterShadow = if (showRight && safeShadow > 0 && rightShadowRight <= viewportWidth) {
            val sTop = if (showTop && topBarTop - safeShadow >= 0) topBarTop - safeShadow else vTop
            val sBottom = if (showBottom && bottomBarBottom + safeShadow <= viewportHeight) bottomBarBottom + safeShadow else vBottom
            FrameRect(rightBarRight.toFloat(), sTop.toFloat(), rightShadowRight.toFloat(), sBottom.toFloat())
        } else {
            null
        }

        val bottomShadowBottom = bottomBarBottom + safeShadow
        val bottomOuterShadow = if (showBottom && safeShadow > 0 && bottomShadowBottom <= viewportHeight) {
            val sLeft = if (showLeft && leftBarLeft - safeShadow >= 0) leftBarLeft - safeShadow else hLeft
            val sRight = if (showRight && rightBarRight + safeShadow <= viewportWidth) rightBarRight + safeShadow else hRight
            FrameRect(sLeft.toFloat(), bottomBarBottom.toFloat(), sRight.toFloat(), bottomShadowBottom.toFloat())
        } else {
            null
        }

        return OuterFrameLayout(
            showLeft = showLeft,
            showTop = showTop,
            showRight = showRight,
            showBottom = showBottom,
            leftBar = leftBar,
            topBar = topBar,
            rightBar = rightBar,
            bottomBar = bottomBar,
            leftOuterShadow = leftOuterShadow,
            topOuterShadow = topOuterShadow,
            rightOuterShadow = rightOuterShadow,
            bottomOuterShadow = bottomOuterShadow,
        )
    }
}
