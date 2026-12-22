package com.example.overlay

import android.graphics.RectF
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CoordinateMapperTest {

    @Test
    fun mapsExactOneToOneCoordinates() {
        val mapped = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = RectF(100f, 200f, 460f, 600f),
            viewWidth = 1080,
            viewHeight = 2400,
            bitmapWidth = 1080,
            bitmapHeight = 2400,
        )
        assertEquals(100, mapped.left)
        assertEquals(200, mapped.top)
        assertEquals(460, mapped.right)
        assertEquals(600, mapped.bottom)
        assertEquals(360, mapped.width())
        assertEquals(400, mapped.height())
    }

    @Test
    fun scalesCoordinatesToOriginalBitmapResolution() {
        val mapped = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = RectF(100f, 200f, 300f, 600f),
            viewWidth = 540,
            viewHeight = 1200,
            bitmapWidth = 1080,
            bitmapHeight = 2400,
        )
        assertEquals(200, mapped.left)
        assertEquals(400, mapped.top)
        assertEquals(600, mapped.right)
        assertEquals(1200, mapped.bottom)
    }

    @Test
    fun clampsOutOfBoundsRectAndNormalizesReversedCorners() {
        val mapped = CoordinateMapper.mapViewRectToBitmapRect(
            viewRect = RectF(1200f, 2500f, -50f, -20f),
            viewWidth = 1080,
            viewHeight = 2400,
            bitmapWidth = 1080,
            bitmapHeight = 2400,
        )
        assertEquals(0, mapped.left)
        assertEquals(0, mapped.top)
        assertEquals(1080, mapped.right)
        assertEquals(2400, mapped.bottom)
    }
}
