package com.example.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OuterFrameGeometryTest {

    @Test
    fun drawsAllFourSidesOutsideCropWithMinimumTwoPxGapAndSharpCorners() {
        val layout = OuterFrameGeometry.compute(
            cropLeft = 100.4f,
            cropTop = 200.7f,
            cropRight = 500.2f,
            cropBottom = 600.1f,
            viewportWidth = 1080,
            viewportHeight = 2400,
            strokePx = 3,
            gapPx = 2,
            shadowPx = 1,
        )

        assertTrue(layout.showLeft)
        assertTrue(layout.showTop)
        assertTrue(layout.showRight)
        assertTrue(layout.showBottom)

        val left = layout.leftBar!!
        val top = layout.topBar!!
        val right = layout.rightBar!!
        val bottom = layout.bottomBar!!

        // Seluruh garis harus berada di luar area crop dengan jarak minimal 2 px
        assertTrue(left.right <= 100f - 2f)
        assertTrue(top.bottom <= 200f - 2f)
        assertTrue(right.left >= 501f + 2f)
        assertTrue(bottom.top >= 601f + 2f)

        // Sudut siku saling bertemu tepat di tepi terluar
        assertEquals(left.left, top.left, 0f)
        assertEquals(right.right, top.right, 0f)
        assertEquals(left.left, bottom.left, 0f)
        assertEquals(right.right, bottom.right, 0f)
        assertEquals(top.top, left.top, 0f)
        assertEquals(bottom.bottom, left.bottom, 0f)

        // Bayangan kontras selalu lebih luar daripada garis utama
        assertTrue(layout.leftOuterShadow!!.right <= left.left)
        assertTrue(layout.topOuterShadow!!.bottom <= top.top)
        assertTrue(layout.rightOuterShadow!!.left >= right.right)
        assertTrue(layout.bottomOuterShadow!!.top >= bottom.bottom)
    }

    @Test
    fun hidesSidesTouchingScreenEdges() {
        val layout = OuterFrameGeometry.compute(
            cropLeft = 0f,
            cropTop = 1f,
            cropRight = 1080f,
            cropBottom = 1800f,
            viewportWidth = 1080,
            viewportHeight = 2400,
            strokePx = 3,
            gapPx = 2,
        )

        assertFalse(layout.showLeft)
        assertFalse(layout.showTop)
        assertFalse(layout.showRight)
        assertTrue(layout.showBottom)

        assertNull(layout.leftBar)
        assertNull(layout.topBar)
        assertNull(layout.rightBar)
        assertNotNull(layout.bottomBar)
        assertTrue(layout.bottomBar!!.top >= 1802f)
    }

    @Test
    fun hidesAllSidesWhenCropCoversFullScreen() {
        val layout = OuterFrameGeometry.compute(
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 1080f,
            cropBottom = 2400f,
            viewportWidth = 1080,
            viewportHeight = 2400,
            strokePx = 3,
            gapPx = 2,
        )

        assertFalse(layout.showLeft)
        assertFalse(layout.showTop)
        assertFalse(layout.showRight)
        assertFalse(layout.showBottom)
    }
}
