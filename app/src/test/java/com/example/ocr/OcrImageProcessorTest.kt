package com.example.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrImageProcessorTest {

    @Test
    fun imageModeDefaultsToNormalForNullOrUnknownKey() {
        assertEquals(OcrImageMode.NORMAL, OcrImageMode.fromStorageKey(null))
        assertEquals(OcrImageMode.NORMAL, OcrImageMode.fromStorageKey("unknown_mode"))
        assertEquals(OcrImageMode.HIGH_CONTRAST, OcrImageMode.fromStorageKey("high_contrast"))
        assertEquals(OcrImageMode.INVERTED, OcrImageMode.fromStorageKey("inverted"))
        assertEquals(OcrImageMode.WHITE_TEXT_ONLY, OcrImageMode.fromStorageKey("white_text_only"))
    }

    @Test
    fun computeUpscaleFactorUses3xForTiny2xForSmallAndCapsLarge() {
        // Subtitle strip sangat kecil -> 3x
        assertEquals(3, OcrImageProcessor.computeUpscaleFactor(600, 80))
        // Teks kecil -> 2x
        assertEquals(2, OcrImageProcessor.computeUpscaleFactor(700, 180))
        // Lebar besar tetapi sangat pendek, masih muat 3x di bawah 3200px
        assertEquals(3, OcrImageProcessor.computeUpscaleFactor(1000, 90))
        // Lebar sangat lebar sehingga 3x melampaui 3200px -> jatuh ke 2x
        assertEquals(2, OcrImageProcessor.computeUpscaleFactor(1400, 90))
        // Area cukup besar -> 1x
        assertEquals(1, OcrImageProcessor.computeUpscaleFactor(1000, 300))
        // Dimensi tidak valid -> 1x
        assertEquals(1, OcrImageProcessor.computeUpscaleFactor(0, 100))
    }

    @Test
    fun isWhiteTextPixelMatchesNeutralBrightPixelsAndRejectsColors() {
        assertTrue(OcrImageProcessor.isWhiteTextPixel(255, 255, 255))
        assertTrue(OcrImageProcessor.isWhiteTextPixel(220, 222, 218))
        assertTrue(OcrImageProcessor.isWhiteTextPixel(190, 185, 195))

        // Teks gelap atau latar warna cerah non-putih ditolak
        assertFalse(OcrImageProcessor.isWhiteTextPixel(0, 0, 0))
        assertFalse(OcrImageProcessor.isWhiteTextPixel(120, 120, 120))
        assertFalse(OcrImageProcessor.isWhiteTextPixel(255, 220, 40)) // Kuning cerah
        assertFalse(OcrImageProcessor.isWhiteTextPixel(255, 60, 60)) // Merah cerah
        assertFalse(OcrImageProcessor.isWhiteTextPixel(60, 180, 255)) // Biru cerah
    }
}
