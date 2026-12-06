package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal object OcrPersonGeometry {
    fun padded(box: Rect): Rect = Rect(box).apply {
        val pad = maxOf(2, ceil(height() * 0.12).toInt())
        inset(-pad, -pad)
    }

    fun candidates(
        line: String, boxes: List<Rect?>, tile: Bitmap, structured: List<IntRange>, people: List<IntRange>,
    ): List<Rect> {
        fun symbolBounds(range: IntRange): Rect? {
            val box = Rect().apply { for (i in range) boxes[i]?.let(::union) }
            return if (box.isEmpty) null else padded(box)
        }
        if (people.isEmpty()) return structured.mapNotNull(::symbolBounds)
        val rules = structured.mapNotNull { range -> symbolBounds(range)?.let { range to it } }
        val grid = hanGrid(line, boxes, tile)
        val names = people.mapNotNull { range -> (grid?.bounds(range) ?: symbolBounds(range))?.let { range to it } }
        return buildList {
            var lastEnd = -1
            for ((range, box) in (rules + names).sortedBy { it.first.first }) {
                if (range.first <= lastEnd) last().union(box) else add(box)
                lastEnd = maxOf(lastEnd, range.last)
            }
        }
    }

    /** Tesseract can recognize every Han character yet assign part of the next glyph to
     * its symbol (sometimes even the entire word). Use a fixed-width row only when each
     * predicted character boundary is supported by an actual blank column. */
    private fun hanGrid(line: String, boxes: List<Rect?>, tile: Bitmap): HanGrid? {
        val offsets = mutableListOf<Int>()
        var offset = 0
        while (offset < line.length) {
            val cp = line.codePointAt(offset)
            if (!Character.isWhitespace(cp)) {
                if (Character.UnicodeScript.of(cp) != Character.UnicodeScript.HAN && cp !in punctuation) return null
                offsets.add(offset)
            }
            offset += Character.charCount(cp)
        }
        if (offsets.size < 2) return null
        val area = Rect().apply { boxes.filterNotNull().forEach(::union) }
        val approxPitch = area.width() / offsets.size
        if (approxPitch < 5 || area.height() !in approxPitch / 2..approxPitch * 2) return null
        area.inset(-maxOf(2, approxPitch / 4), -maxOf(2, approxPitch / 6))
        if (!area.intersect(0, 0, tile.width, tile.height) || area.height() < 3) return null
        val tops = IntArray(area.width()) { area.bottom }
        val bottoms = IntArray(area.width()) { area.top }
        val upper = IntArray(area.width())
        val lower = IntArray(area.width())
        val row = IntArray(area.width())
        tile.getPixels(upper, 0, row.size, area.left, area.top, row.size, 1)
        tile.getPixels(lower, 0, row.size, area.left, area.bottom - 1, row.size, 1)
        for (y in area.top + 1 until area.bottom - 1) {
            tile.getPixels(row, 0, row.size, area.left, y, row.size, 1)
            for (x in row.indices) {
                if (contrast(row[x], upper[x]) < 28 || contrast(row[x], lower[x]) < 28) continue
                tops[x] = minOf(tops[x], y)
                bottoms[x] = y + 1
            }
        }
        val left = tops.indexOfFirst { it < area.bottom }
        if (left < 0) return null
        val right = tops.indexOfLast { it < area.bottom } + 1
        // Terminal Chinese stops/commas occupy the leading part of the last full-width cell.
        val shortEnd = line.codePointAt(offsets.last()) in leadingPunctuation
        val pitch = (right - left) / (offsets.size - if (shortEnd) 0.65 else 0.0)
        val height = bottoms.max() - tops.min()
        if (height !in (pitch * 0.60).toInt()..(pitch * 1.30).toInt()) return null
        val cuts = IntArray(offsets.size + 1)
        cuts[0] = left
        cuts[cuts.lastIndex] = right
        for (i in 1 until offsets.size) {
            val expected = (left + pitch * i).roundToInt()
            val radius = maxOf(2, (pitch * 0.14).roundToInt())
            val blank = (maxOf(cuts[i - 1] + 1, expected - radius)..minOf(right - 1, expected + radius))
                .filter { tops[it] == area.bottom }.minByOrNull { abs(it - expected) } ?: return null
            var start = blank
            var end = blank
            while (start > left && tops[start - 1] == area.bottom) start--
            while (end + 1 < right && tops[end + 1] == area.bottom) end++
            cuts[i] = (start + end + 1) / 2
            if (cuts[i] <= cuts[i - 1]) return null
        }
        return HanGrid(offsets, area, cuts, tops, bottoms)
    }

    private class HanGrid(
        val offsets: List<Int>, val area: Rect, val cuts: IntArray, val tops: IntArray, val bottoms: IntArray,
    ) {
        fun bounds(range: IntRange): Rect? {
            val first = offsets.indexOfFirst { it in range }
            val last = offsets.indexOfLast { it in range }
            if (first < 0) return null
            val box = Rect()
            for (x in cuts[first] until cuts[last + 1]) {
                if (tops[x] < bottoms[x]) box.union(area.left + x, tops[x], area.left + x + 1, bottoms[x])
            }
            if (box.isEmpty) return null
            return padded(box).apply {
                if (first > 0) left = maxOf(left, area.left + cuts[first])
                if (last < offsets.lastIndex) right = minOf(right, area.left + cuts[last + 1])
            }
        }
    }

    private fun contrast(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)),
    )
    private val punctuation = "。，、：；！？（）《》「」【】.,:;!?".map { it.code }.toSet()
    private val leadingPunctuation = "。，、.,".map { it.code }.toSet()
}
