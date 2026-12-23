package com.example.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrScriptAndRtlLayoutTest {

    @Test
    fun detectsJapaneseKanaHangulAndArabic() {
        assertTrue(OcrTextLayoutBuilder.containsJapaneseKana("こんにちは世界"))
        assertTrue(OcrTextLayoutBuilder.containsJapaneseKana("カタカナ"))
        assertFalse(OcrTextLayoutBuilder.containsJapaneseKana("你好世界"))

        assertTrue(OcrTextLayoutBuilder.containsHangul("안녕하세요"))
        assertFalse(OcrTextLayoutBuilder.containsHangul("Hello"))

        assertTrue(OcrTextLayoutBuilder.containsArabic("مرحبا بالعالم"))
        assertFalse(OcrTextLayoutBuilder.containsArabic("Halo dunia"))
    }

    @Test
    fun countsCjkWideCharactersAsTwoUnits() {
        assertEquals(6, OcrTextLayoutBuilder.displayWidthUnits("あいaB"))
        assertEquals(5, OcrTextLayoutBuilder.displayWidthUnits("한글a"))
        assertEquals(6, OcrTextLayoutBuilder.displayWidthUnits("你a好b"))
    }

    @Test
    fun reconstructsJapaneseWithoutSpacesBetweenAdjacentKanaAndHan() {
        val words = listOf(
            OcrWordBox("今日", left = 0, top = 0, right = 40, bottom = 20),
            OcrWordBox("は", left = 42, top = 0, right = 62, bottom = 20),
            OcrWordBox("晴れ", left = 64, top = 0, right = 104, bottom = 20),
        )
        assertEquals("今日は晴れ", OcrTextLayoutBuilder.reconstruct(words))
    }

    @Test
    fun reconstructsArabicRowRightToLeftWithRightMarginIndentation() {
        val words = listOf(
            // Baris 1: kanan ke kiri "مرحبا" (kanan: 300) lalu "بك" (kanan: 210)
            OcrWordBox("مرحبا", left = 220, top = 0, right = 300, bottom = 24),
            OcrWordBox("بك", left = 160, top = 0, right = 208, bottom = 24),
            // Baris 2: menjorok ke kiri dari tepi kanan 300 -> 240 (selisih ~60px)
            OcrWordBox("عالم", left = 180, top = 30, right = 240, bottom = 54),
        )
        val result = OcrTextLayoutBuilder.reconstruct(words, rightToLeft = true)
        val lines = result.split('\n')
        assertEquals(2, lines.size)
        assertEquals("مرحبا بك", lines[0])
        assertTrue("Baris kedua harus menjorok: '${lines[1]}'", lines[1].startsWith(" ") && lines[1].trim() == "عالم")
    }
}
