package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import kotlin.math.abs

/** An explicit field label in the sparse pass, possibly in a different OCR block from its value. */
internal data class ContactField(val label: Rect, val phone: Boolean) {
    companion object {
        private val phones = setOf(
            "手机", "手机号", "手机号码", "电话", "电话号码", "手機", "手機號", "手機號碼", "電話", "電話號碼",
            "phone", "phonenumber", "mobile", "mobilenumber", "telephone",
        )
        private val emails = setOf("邮箱", "电子邮箱", "邮件地址", "电子邮件", "郵箱", "電子郵箱", "電子郵件", "email", "e-mail", "emailaddress")

        fun fromLine(line: String, boxes: List<Rect?>): ContactField? {
            val colon = line.indexOfFirst { it == ':' || it == '：' }
            val end = if (colon >= 0) colon + 1 else line.length
            if (end !in 2..32) return null
            val name = line.take(if (colon >= 0) colon else end).filterNot(Char::isWhitespace).lowercase()
            val phone = name in phones
            if (!phone && name !in emails) return null
            val bounds = Rect()
            for (i in 0 until end) boxes[i]?.let(bounds::union)
            return ContactField(bounds, phone)
        }
    }

    /** Isolate the first run of printed glyphs on the same baseline. The box includes ink the
     * sparse OCR omitted, and stops at the whitespace before a separate action or column. */
    fun valueInk(tile: Bitmap): Rect? {
        val h = label.height()
        if (h !in 6..tile.height / 2 || label.right !in 1 until tile.width) return null
        val top = (label.top - h / 2).coerceAtLeast(0)
        val bottom = (label.bottom + h / 2).coerceAtMost(tile.height)
        val column = IntArray(bottom - top)
        val value = Rect()
        for (x in label.right until tile.width) {
            tile.getPixels(column, 0, 1, x, top, 1, column.size)
            var first = column.size
            var last = -1
            // Compare against the background above and below the row, including in dark mode.
            for (i in 1 until column.lastIndex) {
                if (contrast(column[i], column.first()) >= 32 && contrast(column[i], column.last()) >= 32) {
                    first = minOf(first, i)
                    last = i
                }
            }
            if (last < first) continue
            if (!value.isEmpty && x - value.right > maxOf(3, value.height() / 2)) break
            value.union(x, top + first, x + 1, top + last + 1)
        }
        return value.takeIf { !it.isEmpty && it.width() >= h * 2 && it.height() in h / 4..h * 3 / 2 }
    }

    private fun contrast(a: Int, b: Int) = maxOf(
        abs(Color.red(a) - Color.red(b)), abs(Color.green(a) - Color.green(b)), abs(Color.blue(a) - Color.blue(b)),
    )
}
