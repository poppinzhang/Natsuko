package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A small single-line OCR image, with the transform back to the original tile. */
internal class NameOcrLine private constructor(val bitmap: Bitmap, private val ink: Rect, private val content: Rect) {
    fun toTile(box: Rect): Rect {
        val sx = ink.width().toDouble() / content.width()
        val sy = ink.height().toDouble() / content.height()
        return Rect(
            ink.left + floor((box.left - content.left) * sx).toInt(),
            ink.top + floor((box.top - content.top) * sy).toInt(),
            ink.left + ceil((box.right - content.left) * sx).toInt(),
            ink.top + ceil((box.bottom - content.top) * sy).toInt(),
        )
    }

    companion object {
        fun from(tile: Bitmap, symbols: Rect): NameOcrLine? {
            val margin = maxOf(2, symbols.height() / 4)
            val area = Rect(symbols).apply { inset(-margin, -margin) }
            if (!area.intersect(0, 0, tile.width, tile.height) || area.height() < 3) return null
            val background = tile.getPixel(area.left, area.top)
            val row = IntArray(area.width())
            val ink = Rect()
            for (y in area.top until area.bottom) {
                tile.getPixels(row, 0, row.size, area.left, y, row.size, 1)
                for (x in row.indices) {
                    val color = row[x]
                    if (maxOf(abs(Color.red(color) - Color.red(background)),
                            abs(Color.green(color) - Color.green(background)),
                            abs(Color.blue(color) - Color.blue(background))) >= 12) {
                        ink.union(area.left + x, y, area.left + x + 1, y + 1)
                    }
                }
            }
            // A textured background or neighboring line touching the boundary cannot be isolated reliably.
            if (ink.isEmpty || ink.top == area.top || ink.bottom == area.bottom) return null
            val padding = 8
            val scale = minOf(28.0 / ink.height(), 2048.0 / ink.width())
            val width = (ink.width() * scale).toInt().coerceAtLeast(1)
            val height = (ink.height() * scale).roundToInt().coerceAtLeast(1)
            val content = Rect(padding, padding, width + padding, height + padding)
            val image = Bitmap.createBitmap(width + 2 * padding, height + 2 * padding, Bitmap.Config.ARGB_8888)
            Canvas(image).apply {
                drawColor(background)
                drawBitmap(tile, ink, content, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            return NameOcrLine(image, ink, content)
        }
    }
}
