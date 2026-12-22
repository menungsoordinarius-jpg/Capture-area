package com.example.translate

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class ParagraphTranslationHelperTest {

    @Test
    fun translatesPerParagraphPreservingBlankLinesAndIndentation() = runTest {
        val input = "Hello world\nsecond line\n\n     Indented block"
        val calls = mutableListOf<String>()

        val output = ParagraphTranslationHelper.translatePreservingLayout(input) { paragraph ->
            calls.add(paragraph)
            when (paragraph) {
                "Hello world second line" -> "Halo dunia baris kedua"
                "Indented block" -> "Blok menjorok"
                else -> paragraph
            }
        }

        assertEquals(listOf("Hello world second line", "Indented block"), calls)
        assertEquals("Halo dunia baris kedua\n\n     Blok menjorok", output)
    }

    @Test
    fun splitsSubLinesWithSignificantIndentJump() = runTest {
        val input = "Text text\n     Text"
        val calls = mutableListOf<String>()

        val output = ParagraphTranslationHelper.translatePreservingLayout(input) { paragraph ->
            calls.add(paragraph)
            "ID:$paragraph"
        }

        assertEquals(listOf("Text text", "Text"), calls)
        assertEquals("ID:Text text\n     ID:Text", output)
    }
}
