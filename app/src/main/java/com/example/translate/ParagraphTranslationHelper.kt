package com.example.translate

import kotlin.math.abs

/**
 * Representasi segmen teks untuk terjemahan per paragraf dengan baris kosong & indentasi terjaga.
 */
sealed class TextSegment {
    /** Baris kosong atau hanya spasi yang harus dipertahankan persis apa adanya. */
    data class BlankLine(val raw: String) : TextSegment()

    /** Paragraf/baris teks dengan awalan spasi (indentasi) yang dipertahankan. */
    data class Paragraph(
        val leadingIndent: String,
        val content: String,
    ) : TextSegment()
}

/**
 * Memecah teks OCR menjadi paragraf-paragraf logis sambil menjaga baris kosong dan indentasi.
 * Memisahkan juga baris yang memiliki lonjakan indentasi signifikan (>= 2 spasi) agar
 * tampilan seperti:
 *   "Text text"
 *   "     Text"
 * tetap menjorok setelah diterjemahkan.
 */
object ParagraphTranslationHelper {

    fun splitIntoSegments(text: String): List<TextSegment> {
        if (text.isEmpty()) return emptyList()

        val lines = text.split('\n')
        val segments = mutableListOf<TextSegment>()

        var currentIndent: String? = null
        val currentLines = mutableListOf<String>()

        fun flushParagraph() {
            val indent = currentIndent ?: return
            if (currentLines.isEmpty()) return
            val joined = currentLines.joinToString(separator = " ")
            segments.add(TextSegment.Paragraph(leadingIndent = indent, content = joined))
            currentIndent = null
            currentLines.clear()
        }

        for (rawLine in lines) {
            if (rawLine.isBlank()) {
                flushParagraph()
                segments.add(TextSegment.BlankLine(rawLine))
                continue
            }

            val leadingCount = rawLine.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val indent = rawLine.substring(0, leadingCount)
            val body = rawLine.substring(leadingCount).trimEnd()

            val prevIndent = currentIndent
            if (prevIndent == null) {
                currentIndent = indent
                currentLines.add(body)
            } else if (abs(indent.length - prevIndent.length) >= 2) {
                // Indentasi berbeda jauh -> pisahkan sebagai segmen agar posisi menjorok tetap terjaga
                flushParagraph()
                currentIndent = indent
                currentLines.add(body)
            } else {
                currentLines.add(body)
            }
        }

        flushParagraph()
        return segments
    }

    suspend fun translatePreservingLayout(
        text: String,
        translateParagraph: suspend (String) -> String,
    ): String {
        val segments = splitIntoSegments(text)
        if (segments.isEmpty()) return ""

        val result = StringBuilder()
        for (index in segments.indices) {
            if (index > 0) result.append('\n')
            when (val seg = segments[index]) {
                is TextSegment.BlankLine -> result.append(seg.raw)
                is TextSegment.Paragraph -> {
                    val translated = translateParagraph(seg.content)
                    result.append(seg.leadingIndent)
                    result.append(translated)
                }
            }
        }
        return result.toString()
    }
}
