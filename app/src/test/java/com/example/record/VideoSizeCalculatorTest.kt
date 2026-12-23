package com.example.record

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSizeCalculatorTest {

    @Test
    fun roundsOddCropDownToEvenWithoutUpscaling() {
        val (w, h) = VideoSizeCalculator.computeTargetVideoSize(
            cropWidth = 361,
            cropHeight = 403,
            minSupportedWidth = 64,
            maxSupportedWidth = 1920,
            minSupportedHeight = 64,
            maxSupportedHeight = 1920,
            widthAlignment = 2,
            heightAlignment = 2,
        )
        assertEquals(360, w)
        assertEquals(402, h)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
    }

    @Test
    fun scalesDownProportionallyWhenExceedingEncoderLimit() {
        val (w, h) = VideoSizeCalculator.computeTargetVideoSize(
            cropWidth = 2400,
            cropHeight = 1200,
            minSupportedWidth = 64,
            maxSupportedWidth = 1920,
            minSupportedHeight = 64,
            maxSupportedHeight = 1080,
            widthAlignment = 16,
            heightAlignment = 16,
        )
        assertTrue(w <= 1920 && h <= 1080)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
        assertEquals(1920, w)
        assertEquals(960, h)
    }

    @Test
    fun respectsAlignmentWithoutUpscalingNormalCrop() {
        val (w, h) = VideoSizeCalculator.computeTargetVideoSize(
            cropWidth = 720,
            cropHeight = 1280,
            minSupportedWidth = 96,
            maxSupportedWidth = 1920,
            minSupportedHeight = 96,
            maxSupportedHeight = 1920,
            widthAlignment = 16,
            heightAlignment = 16,
        )
        assertEquals(720, w)
        assertEquals(1280, h)
    }

    @Test
    fun detectsFullscreenOrNoRoomForFloatingStopButton() {
        // Area memenuhi layar -> sembunyikan tombol mengambang
        assertTrue(
            VideoSizeCalculator.shouldHideFloatingControls(
                left = 0f,
                top = 0f,
                right = 1080f,
                bottom = 2400f,
                viewWidth = 1080,
                viewHeight = 2400,
                safeTop = 80f,
                safeBottom = 60f,
                requiredPillHeight = 140f,
                gap = 20f,
            ),
        )

        // Area kecil di tengah -> tampilkan tombol di luar bingkai
        assertFalse(
            VideoSizeCalculator.shouldHideFloatingControls(
                left = 100f,
                top = 600f,
                right = 900f,
                bottom = 1200f,
                viewWidth = 1080,
                viewHeight = 2400,
                safeTop = 80f,
                safeBottom = 60f,
                requiredPillHeight = 140f,
                gap = 20f,
            ),
        )

        // Area pendek tetapi melebar & menyisakan ruang atas/bawah sempit -> sembunyikan
        assertTrue(
            VideoSizeCalculator.shouldHideFloatingControls(
                left = 100f,
                top = 120f,
                right = 900f,
                bottom = 2300f,
                viewWidth = 1080,
                viewHeight = 2400,
                safeTop = 80f,
                safeBottom = 60f,
                requiredPillHeight = 140f,
                gap = 20f,
            ),
        )
    }

    @Test
    fun formatsDurationProperly() {
        assertEquals("00:00", VideoSizeCalculator.formatDuration(0L))
        assertEquals("00:09", VideoSizeCalculator.formatDuration(9_500L))
        assertEquals("01:05", VideoSizeCalculator.formatDuration(65_000L))
        assertEquals("1:02:03", VideoSizeCalculator.formatDuration(3_723_000L))
    }
}
