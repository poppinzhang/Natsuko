package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.model.VisibleWatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkPlacement
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Center of one text stamp in image pixels; the stamp is rotated clockwise by [rotationDegrees] around it. */
data class WatermarkDrawPlacement(val cx: Float, val cy: Float, val rotationDegrees: Float)

/**
 * Pure geometry for visible text watermarks. Every distance scales with the image, so a preview
 * computed at the source dimensions matches the full-resolution export exactly.
 */
object VisibleWatermarkLayout {
    const val MAX_TILED_STAMPS = 600
    private const val MIN_TEXT_SIZE_PX = 12f
    private const val MAX_TILED_ROWS = 20_000
    private const val MAX_STEP_EXPANSIONS = 64
    private const val STEP_EXPANSION = 1.15f

    fun computeTextSizePx(imageWidth: Int, imageHeight: Int, sizePercent: Int): Float {
        val minDim = minOf(imageWidth, imageHeight).coerceAtLeast(1).toFloat()
        val percent = sizePercent.coerceIn(WatermarkOptions.MIN_SIZE_PERCENT, WatermarkOptions.MAX_SIZE_PERCENT)
        // Small images keep legible text, but never text taller than half of the shorter edge.
        val floor = minOf(MIN_TEXT_SIZE_PX, minDim * 0.5f).coerceAtLeast(1f)
        return (minDim * percent / 100f).coerceAtLeast(floor)
    }

    fun computePlacements(
        imageWidth: Int,
        imageHeight: Int,
        textWidth: Float,
        textHeight: Float,
        options: VisibleWatermarkOptions,
    ): List<WatermarkDrawPlacement> {
        if (imageWidth <= 0 || imageHeight <= 0) return emptyList()
        if (!textWidth.isFinite() || !textHeight.isFinite() || textWidth <= 0f || textHeight <= 0f) return emptyList()
        val rotation = options.rotationDegrees.coerceIn(WatermarkOptions.MIN_ROTATION, WatermarkOptions.MAX_ROTATION).toFloat()
        return if (options.placement == WatermarkPlacement.TILED) {
            tiled(imageWidth, imageHeight, textWidth, textHeight, rotation, options.spacing.factor)
        } else {
            listOf(single(imageWidth, imageHeight, textWidth, textHeight, rotation, options.placement))
        }
    }

    private fun single(
        width: Int,
        height: Int,
        textWidth: Float,
        textHeight: Float,
        rotation: Float,
        placement: WatermarkPlacement,
    ): WatermarkDrawPlacement {
        val pad = maxOf(minOf(width, height) * 0.045f, textHeight * 0.65f)
        val radians = Math.toRadians(rotation.toDouble())
        val cos = abs(cos(radians)).toFloat()
        val sin = abs(sin(radians)).toFloat()
        // Half extents of the rotated text's axis-aligned bounding box.
        val halfW = (cos * textWidth + sin * textHeight) / 2f
        val halfH = (sin * textWidth + cos * textHeight) / 2f
        val x = when (placement) {
            WatermarkPlacement.TOP_LEFT, WatermarkPlacement.BOTTOM_LEFT -> pad + halfW
            WatermarkPlacement.TOP_RIGHT, WatermarkPlacement.BOTTOM_RIGHT -> width - pad - halfW
            else -> width / 2f
        }
        val y = when (placement) {
            WatermarkPlacement.TOP_LEFT, WatermarkPlacement.TOP_RIGHT -> pad + halfH
            WatermarkPlacement.BOTTOM_LEFT, WatermarkPlacement.BOTTOM_RIGHT -> height - pad - halfH
            else -> height / 2f
        }
        return WatermarkDrawPlacement(fitInside(x, halfW, width), fitInside(y, halfH, height), rotation)
    }

    /** Keeps a stamp inside the frame; text larger than the frame stays centered instead. */
    private fun fitInside(value: Float, half: Float, size: Int): Float =
        if (half * 2f >= size) size / 2f else value.coerceIn(half, size - half)

    private fun tiled(
        width: Int,
        height: Int,
        textWidth: Float,
        textHeight: Float,
        rotation: Float,
        spacingFactor: Float,
    ): List<WatermarkDrawPlacement> {
        val minDim = minOf(width, height).toFloat()
        var stepX = maxOf(textWidth + textHeight * 1.4f, minDim * 0.22f) * spacingFactor
        var stepY = maxOf(textHeight * 3.0f, minDim * 0.16f) * spacingFactor
        val margin = hypot(textWidth, textHeight) * 0.6f
        // Expand the lattice up front for pathological aspect ratios so the enumeration below stays bounded.
        val estimate = (width + 2.0 * margin) * (height + 2.0 * margin) / (stepX.toDouble() * stepY)
        if (estimate > MAX_TILED_STAMPS) {
            val scale = sqrt(estimate / MAX_TILED_STAMPS).toFloat()
            stepX *= scale
            stepY *= scale
        }
        repeat(MAX_STEP_EXPANSIONS) {
            enumerateTiles(width, height, stepX, stepY, margin, rotation)?.let { return it }
            stepX *= STEP_EXPANSION
            stepY *= STEP_EXPANSION
        }
        return listOf(WatermarkDrawPlacement(width / 2f, height / 2f, rotation))
    }

    /**
     * Brick-staggered lattice in the text's rotated frame, centered on the image center. Each row is
     * clipped analytically to the image rectangle expanded by [margin], so only stamps that can touch
     * the image are visited. Returns null when the lattice exceeds [MAX_TILED_STAMPS].
     */
    private fun enumerateTiles(
        width: Int,
        height: Int,
        stepX: Float,
        stepY: Float,
        margin: Float,
        rotation: Float,
    ): List<WatermarkDrawPlacement>? {
        val centerX = width / 2.0
        val centerY = height / 2.0
        val radians = Math.toRadians(rotation.toDouble())
        val cos = cos(radians)
        val sin = sin(radians)
        val left = -margin - centerX
        val right = width + margin - centerX
        val top = -margin - centerY
        val bottom = height + margin - centerY
        // Image point = center + u * (cos, sin) + v * (-sin, cos); v indexes rows.
        var vMin = Double.POSITIVE_INFINITY
        var vMax = Double.NEGATIVE_INFINITY
        for (dx in doubleArrayOf(left, right)) {
            for (dy in doubleArrayOf(top, bottom)) {
                val v = -dx * sin + dy * cos
                vMin = minOf(vMin, v)
                vMax = maxOf(vMax, v)
            }
        }
        val firstRow = ceil(vMin / stepY).toLong()
        val lastRow = floor(vMax / stepY).toLong()
        if (lastRow - firstRow + 1 > MAX_TILED_ROWS) return null

        val placements = ArrayList<WatermarkDrawPlacement>()
        for (row in firstRow..lastRow) {
            val v = row * stepY.toDouble()
            val offset = if (Math.floorMod(row, 2L) == 1L) stepX / 2.0 else 0.0
            val alongX = uRange(cos, left + v * sin, right + v * sin) ?: continue
            val alongY = uRange(sin, top - v * cos, bottom - v * cos) ?: continue
            val uStart = maxOf(alongX.start, alongY.start)
            val uEnd = minOf(alongX.endInclusive, alongY.endInclusive)
            if (uStart > uEnd) continue
            val firstColumn = ceil((uStart - offset) / stepX).toLong()
            val lastColumn = floor((uEnd - offset) / stepX).toLong()
            if (lastColumn < firstColumn) continue
            if (placements.size + (lastColumn - firstColumn + 1) > MAX_TILED_STAMPS) return null
            for (column in firstColumn..lastColumn) {
                val u = column * stepX.toDouble() + offset
                placements += WatermarkDrawPlacement(
                    cx = (centerX + u * cos - v * sin).toFloat(),
                    cy = (centerY + u * sin + v * cos).toFloat(),
                    rotationDegrees = rotation,
                )
            }
        }
        return placements
    }

    /** Values of u with u * [k] in [[low], [high]], or null when none exist. */
    private fun uRange(k: Double, low: Double, high: Double): ClosedFloatingPointRange<Double>? = when {
        abs(k) < 1e-9 -> if (low <= 0.0 && high >= 0.0) Double.NEGATIVE_INFINITY..Double.POSITIVE_INFINITY else null
        k > 0.0 -> (low / k)..(high / k)
        else -> (high / k)..(low / k)
    }
}
