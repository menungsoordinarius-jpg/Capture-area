package com.example.overlay

import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * Mengonversi koordinat sentuh/tampilan (view space) ke koordinat piksel bitmap asli
 * secara presisi tanpa distorsi scaling.
 */
object CoordinateMapper {

    /**
     * Memetakan [viewRect] dari ukuran tampilan ([viewWidth] x [viewHeight])
     * ke [Rect] piksel dalam rentang bitmap ([bitmapWidth] x [bitmapHeight]).
     */
    fun mapViewRectToBitmapRect(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): Rect {
        if (viewWidth <= 0 || viewHeight <= 0 || bitmapWidth <= 0 || bitmapHeight <= 0) {
            return Rect(0, 0, 0, 0)
        }

        val scaleX = bitmapWidth.toFloat() / viewWidth.toFloat()
        val scaleY = bitmapHeight.toFloat() / viewHeight.toFloat()

        val rawLeft = (minOf(viewRect.left, viewRect.right) * scaleX).roundToInt()
        val rawTop = (minOf(viewRect.top, viewRect.bottom) * scaleY).roundToInt()
        val rawRight = (maxOf(viewRect.left, viewRect.right) * scaleX).roundToInt()
        val rawBottom = (maxOf(viewRect.top, viewRect.bottom) * scaleY).roundToInt()

        val left = rawLeft.coerceIn(0, (bitmapWidth - 1).coerceAtLeast(0))
        val top = rawTop.coerceIn(0, (bitmapHeight - 1).coerceAtLeast(0))
        val right = rawRight.coerceIn(left + 1, bitmapWidth)
        val bottom = rawBottom.coerceIn(top + 1, bitmapHeight)

        return Rect(left, top, right, bottom)
    }

    /**
     * Menghitung lebar dan tinggi piksel asli untuk label dimensi (mis. 360 × 400).
     */
    fun calculateBitmapPixelSize(
        viewRect: RectF,
        viewWidth: Int,
        viewHeight: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): Pair<Int, Int> {
        val mapped = mapViewRectToBitmapRect(viewRect, viewWidth, viewHeight, bitmapWidth, bitmapHeight)
        return mapped.width().coerceAtLeast(0) to mapped.height().coerceAtLeast(0)
    }
}
