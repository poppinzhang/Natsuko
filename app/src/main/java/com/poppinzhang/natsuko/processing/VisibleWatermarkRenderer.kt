package com.poppinzhang.natsuko.processing

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.graphics.withTranslation
import com.poppinzhang.natsuko.model.VisibleWatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkOptions
import kotlin.math.roundToInt

object VisibleWatermarkRenderer {
    /**
     * Draws [text] onto [canvas] in a [width] × [height] image coordinate space.
     *
     * Size, spacing, and placement depend only on these dimensions and [options]. For an exact
     * preview, scale the preview canvas by previewWidth / sourceWidth and pass the source dimensions.
     */
    fun drawVisibleWatermark(
        canvas: Canvas,
        width: Int,
        height: Int,
        text: String,
        options: VisibleWatermarkOptions,
    ) {
        val lines = textLines(text)
        if (lines.isEmpty() || width <= 0 || height <= 0) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            textSize = VisibleWatermarkLayout.computeTextSizePx(width, height, options.sizePercent)
            color = colorWithOpacity(options.color, options.opacityPercent)
        }
        val metrics = paint.fontMetrics
        val lineHeight = metrics.descent - metrics.ascent
        val textWidth = lines.maxOf { paint.measureText(it) }
        val textHeight = lineHeight * lines.size
        // Baseline of the first line so the whole block is vertically centered on the placement.
        val firstBaseline = -textHeight / 2f - metrics.ascent
        VisibleWatermarkLayout.computePlacements(width, height, textWidth, textHeight, options).forEach { placement ->
            canvas.withTranslation(placement.cx, placement.cy) {
                rotate(placement.rotationDegrees)
                lines.forEachIndexed { index, line ->
                    drawText(line, 0f, firstBaseline + index * lineHeight, paint)
                }
            }
        }
    }

    /** Splits on any newline convention, keeps interior blank lines, and renders tabs as spaces. */
    internal fun textLines(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        return trimmed.lines().map { it.replace('\t', ' ').trimEnd() }
    }

    internal fun colorWithOpacity(color: Int, opacityPercent: Int): Int {
        val opacity = opacityPercent.coerceIn(WatermarkOptions.MIN_OPACITY, WatermarkOptions.MAX_OPACITY)
        val alpha = (opacity * 255f / 100f).roundToInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (alpha shl 24)
    }
}
