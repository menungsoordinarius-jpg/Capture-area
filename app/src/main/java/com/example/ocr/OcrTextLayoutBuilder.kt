package com.example.ocr

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Representasi kotak pembatas (bounding box) satu kata hasil OCR ML Kit.
 */
data class OcrWordBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(1)
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * Menyusun ulang teks OCR berdasarkan bounding box tiap kata agar indentasi,
 * jarak antarkata (termasuk spasi kolom), dan baris kosong tetap mendekati tampilan asli.
 */
object OcrTextLayoutBuilder {

    private const val MAX_LEADING_SPACES = 80
    private const val MAX_INNER_SPACES = 40
    private const val MAX_BLANK_LINES = 5
    private const val NORMAL_WORD_GAP_MULTIPLIER = 1.35f
    private const val HAN_NO_SPACE_GAP_MULTIPLIER = 1.8f
    private const val BLANK_LINE_TRIGGER_MULTIPLIER = 0.85f
    private const val BLANK_LINE_UNIT_MULTIPLIER = 1.25f

    fun isHanCodePoint(codePoint: Int): Boolean {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HAN
    }

    fun isJapaneseKanaCodePoint(codePoint: Int): Boolean {
        val script = Character.UnicodeScript.of(codePoint)
        return script == Character.UnicodeScript.HIRAGANA ||
            script == Character.UnicodeScript.KATAKANA
    }

    fun isHangulCodePoint(codePoint: Int): Boolean {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.HANGUL
    }

    fun isArabicCodePoint(codePoint: Int): Boolean {
        return Character.UnicodeScript.of(codePoint) == Character.UnicodeScript.ARABIC
    }

    fun isCjkWideCodePoint(codePoint: Int): Boolean {
        return isHanCodePoint(codePoint) ||
            isJapaneseKanaCodePoint(codePoint) ||
            isHangulCodePoint(codePoint)
    }

    fun containsHan(text: String): Boolean {
        return containsCodePoint(text, ::isHanCodePoint)
    }

    fun containsJapaneseKana(text: String): Boolean {
        return containsCodePoint(text, ::isJapaneseKanaCodePoint)
    }

    fun containsHangul(text: String): Boolean {
        return containsCodePoint(text, ::isHangulCodePoint)
    }

    fun containsArabic(text: String): Boolean {
        return containsCodePoint(text, ::isArabicCodePoint)
    }

    private fun containsCodePoint(text: String, predicate: (Int) -> Boolean): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (predicate(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    fun displayWidthUnits(text: String): Int {
        var units = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            units += if (isCjkWideCodePoint(cp)) 2 else 1
            i += Character.charCount(cp)
        }
        return units
    }

    private class TextRow(firstWord: OcrWordBox) {
        val words: MutableList<OcrWordBox> = mutableListOf(firstWord)
        var top: Int = firstWord.top
        var bottom: Int = firstWord.bottom
        var centerY: Float = firstWord.centerY

        fun add(word: OcrWordBox) {
            words.add(word)
            top = minOf(top, word.top)
            bottom = maxOf(bottom, word.bottom)
            // Rata-rata pusat vertikal agar baris yang sedikit miring tetap tergabung
            var sum = 0f
            for (w in words) sum += w.centerY
            centerY = sum / words.size
        }

        val height: Int get() = (bottom - top).coerceAtLeast(1)
    }

    fun reconstruct(rawWords: List<OcrWordBox>, rightToLeft: Boolean = false): String {
        val words = rawWords.filter { it.text.isNotBlank() && it.right > it.left && it.bottom > it.top }
        if (words.isEmpty()) return ""

        val medianWordHeight = computeMedian(words.map { it.height.toFloat() }).coerceAtLeast(1f)
        val estimatedCharWidth = estimateCharWidth(words, medianWordHeight)
        val minLeft = words.minOf { it.left }
        val maxRight = words.maxOf { it.right }

        val rows = groupIntoRows(words)
        val builder = StringBuilder()

        for (rowIndex in rows.indices) {
            val row = rows[rowIndex]
            if (rightToLeft) {
                row.words.sortWith(compareByDescending<OcrWordBox> { it.right }.thenByDescending { it.left })
            } else {
                row.words.sortBy { it.left }
            }

            if (rowIndex > 0) {
                val prevRow = rows[rowIndex - 1]
                val verticalGap = row.top - prevRow.bottom
                builder.append('\n')

                if (verticalGap > medianWordHeight * BLANK_LINE_TRIGGER_MULTIPLIER) {
                    val blankLineCount = (verticalGap / (medianWordHeight * BLANK_LINE_UNIT_MULTIPLIER))
                        .roundToInt()
                        .coerceIn(1, MAX_BLANK_LINES)
                    repeat(blankLineCount) {
                        builder.append('\n')
                    }
                }
            }

            // Indentasi awal baris dihitung dari tepi kiri (LTR) atau tepi kanan (RTL)
            val firstWord = row.words.first()
            val indentPx = if (rightToLeft) {
                (maxRight - firstWord.right).coerceAtLeast(0)
            } else {
                (firstWord.left - minLeft).coerceAtLeast(0)
            }
            val indentSpaces = if (indentPx < estimatedCharWidth * 0.5f) {
                0
            } else {
                (indentPx / estimatedCharWidth)
                    .roundToInt()
                    .coerceIn(1, MAX_LEADING_SPACES)
            }
            repeat(indentSpaces) { builder.append(' ') }

            for (wordIndex in row.words.indices) {
                val word = row.words[wordIndex]
                if (wordIndex > 0) {
                    val prevWord = row.words[wordIndex - 1]
                    val gapPx = if (rightToLeft) {
                        prevWord.left - word.right
                    } else {
                        word.left - prevWord.right
                    }
                    val adjacentNoSpaceScript =
                        prevWord.text.lastCodePointIsNoSpaceCjk() && word.text.firstCodePointIsNoSpaceCjk()
                    val gapSpaces = when {
                        adjacentNoSpaceScript && gapPx <= estimatedCharWidth * HAN_NO_SPACE_GAP_MULTIPLIER -> 0
                        gapPx <= estimatedCharWidth * NORMAL_WORD_GAP_MULTIPLIER -> 1
                        else -> (gapPx / estimatedCharWidth)
                            .roundToInt()
                            .coerceIn(2, MAX_INNER_SPACES)
                    }
                    repeat(gapSpaces) { builder.append(' ') }
                }
                builder.append(word.text)
            }
        }

        return builder.toString()
    }

    private fun groupIntoRows(words: List<OcrWordBox>): List<TextRow> {
        val sortedByY = words.sortedWith(compareBy({ it.centerY }, { it.left }))
        val rows = mutableListOf<TextRow>()

        for (word in sortedByY) {
            var bestRow: TextRow? = null
            var bestDistance = Float.MAX_VALUE

            for (row in rows) {
                val overlapTop = maxOf(word.top, row.top)
                val overlapBottom = minOf(word.bottom, row.bottom)
                val overlapHeight = (overlapBottom - overlapTop).coerceAtLeast(0)
                val minHeight = minOf(word.height, row.height).coerceAtLeast(1)
                val overlapRatio = overlapHeight.toFloat() / minHeight.toFloat()

                val centerDistance = abs(word.centerY - row.centerY)
                val maxHeight = maxOf(word.height, row.height).toFloat()

                val isSameRow = overlapRatio >= 0.45f || centerDistance <= maxHeight * 0.5f
                if (isSameRow && centerDistance < bestDistance) {
                    bestDistance = centerDistance
                    bestRow = row
                }
            }

            if (bestRow != null) {
                bestRow.add(word)
            } else {
                rows.add(TextRow(word))
            }
        }

        rows.sortBy { it.centerY }
        return rows
    }

    private fun estimateCharWidth(words: List<OcrWordBox>, medianHeight: Float): Float {
        // Huruf CJK (Han/Kana/Hangul) dihitung selebar 2 karakter agar rasio spasi konsisten
        val perCharWidths = mutableListOf<Float>()
        for (word in words) {
            val widthUnits = displayWidthUnits(word.text)
            if (widthUnits >= 2) {
                val charW = word.width.toFloat() / widthUnits.toFloat()
                // Saring outlier ekstrem (mis. karakter sangat tipis atau sangat melebar)
                if (charW in (medianHeight * 0.22f)..(medianHeight * 1.15f)) {
                    perCharWidths.add(charW)
                }
            }
        }

        if (perCharWidths.isNotEmpty()) {
            return computeMedian(perCharWidths).coerceAtLeast(1f)
        }

        // Fallback jika hanya ada karakter tunggal
        return (medianHeight * 0.55f).coerceAtLeast(1f)
    }

    private fun computeMedian(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 0) {
            (sorted[mid - 1] + sorted[mid]) / 2f
        } else {
            sorted[mid]
        }
    }

    private fun String.lastCodePointIsNoSpaceCjk(): Boolean {
        if (isEmpty()) return false
        val cp = codePointBefore(length)
        return isHanCodePoint(cp) || isJapaneseKanaCodePoint(cp)
    }

    private fun String.firstCodePointIsNoSpaceCjk(): Boolean {
        if (isEmpty()) return false
        val cp = codePointAt(0)
        return isHanCodePoint(cp) || isJapaneseKanaCodePoint(cp)
    }
}
