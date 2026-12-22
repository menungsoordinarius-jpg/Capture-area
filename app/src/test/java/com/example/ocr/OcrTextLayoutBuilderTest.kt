package com.example.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTextLayoutBuilderTest {

    @Test
    fun preservesIndentationAcrossLines() {
        // Contoh sesuai permintaan:
        // "Text text"
        // "     Text"
        val words = listOf(
            OcrWordBox("Text", left = 20, top = 20, right = 92, bottom = 50),
            OcrWordBox("text", left = 104, top = 20, right = 172, bottom = 50),
            OcrWordBox("Text", left = 110, top = 62, right = 182, bottom = 92),
        )

        val result = OcrTextLayoutBuilder.reconstruct(words)
        assertEquals("Text text\n     Text", result)
    }

    @Test
    fun preservesBlankLinesAndWideColumnGaps() {
        val words = listOf(
            OcrWordBox("Nama", left = 0, top = 0, right = 80, bottom = 30),
            OcrWordBox("100", left = 200, top = 0, right = 260, bottom = 30),
            // Baris kosong di antara baris 1 (bottom=30) dan baris 2 (top=82)
            OcrWordBox("Total", left = 0, top = 82, right = 100, bottom = 112),
        )

        val result = OcrTextLayoutBuilder.reconstruct(words)
        val lines = result.split('\n')
        assertEquals(3, lines.size)
        assertEquals("", lines[1])
        assertEquals("Nama      100", lines[0])
        assertEquals("Total", lines[2])
    }

    @Test
    fun joinsAdjacentHanWithoutSpaceAndCountsDoubleWidth() {
        assertTrue(OcrTextLayoutBuilder.containsHan("你好"))
        assertFalse(OcrTextLayoutBuilder.containsHan("Hello"))
        assertEquals(4, OcrTextLayoutBuilder.displayWidthUnits("你好"))
        assertEquals(6, OcrTextLayoutBuilder.displayWidthUnits("你a好b"))

        // Dua kata Han berdekatan (tiap huruf lebar 40px, tinggi 40px -> half-width 20px)
        val words = listOf(
            OcrWordBox("你好", left = 0, top = 0, right = 80, bottom = 40),
            OcrWordBox("世界", left = 84, top = 0, right = 164, bottom = 40),
        )
        assertEquals("你好世界", OcrTextLayoutBuilder.reconstruct(words))
    }

    @Test
    fun preservesWideColumnGapBetweenHanWords() {
        val words = listOf(
            OcrWordBox("姓名", left = 0, top = 0, right = 80, bottom = 40),
            OcrWordBox("张三", left = 180, top = 0, right = 260, bottom = 40),
        )
        assertEquals("姓名     张三", OcrTextLayoutBuilder.reconstruct(words))
    }

    @Test
    fun returnsEmptyStringForBlankInput() {
        assertEquals("", OcrTextLayoutBuilder.reconstruct(emptyList()))
    }
}
