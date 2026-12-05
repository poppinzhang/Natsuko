package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

/**
 * Maps bitmap pixels to canvas pixels with one uniform scale, so the review shows every mask
 * exactly where the export paints it. Viewing zoom and pan never change a mask.
 */
internal class RedactionViewport(
    val imageWidth: Int,
    val imageHeight: Int,
    val width: Float,
    val height: Float,
    val margin: Float,
    val zoom: Float = 1f,
    pan: Offset = Offset.Zero,
) {
    /** Scale that fits the whole image inside the margins at zoom 1; 0 until the canvas is measured. */
    val fit: Float = if (width <= 0f || height <= 0f || imageWidth <= 0 || imageHeight <= 0) {
        0f
    } else {
        minOf((width - 2 * margin) / imageWidth, (height - 2 * margin) / imageHeight).coerceAtLeast(1e-6f)
    }
    val isReady: Boolean get() = fit > 0f
    val scale: Float get() = fit * zoom

    /** Kept in range even after the canvas is resized, for example by rotating the device. */
    val pan: Offset = clampPan(pan, zoom)

    val imageRect: Rect = Rect(
        left = (width - imageWidth * scale) / 2f + this.pan.x,
        top = (height - imageHeight * scale) / 2f + this.pan.y,
        right = (width + imageWidth * scale) / 2f + this.pan.x,
        bottom = (height + imageHeight * scale) / 2f + this.pan.y,
    )

    fun clampPan(value: Offset, zoomValue: Float): Offset {
        if (!isReady) return Offset.Zero
        val maxX = maxOf(0f, (imageWidth * fit * zoomValue - width) / 2f + margin)
        val maxY = maxOf(0f, (imageHeight * fit * zoomValue - height) / 2f + margin)
        return Offset(value.x.coerceIn(-maxX, maxX), value.y.coerceIn(-maxY, maxY))
    }

    /** Pan that keeps the image point under [focus] in place while the zoom becomes [newZoom]. */
    fun panForZoom(focus: Offset, newZoom: Float, drag: Offset = Offset.Zero): Offset {
        val center = Offset(width / 2f, height / 2f)
        val anchored = focus - center - (focus - center - pan) * (newZoom / zoom)
        return clampPan(anchored + drag, newZoom)
    }

    fun toCanvas(mask: IntRect): Rect = Rect(
        left = imageRect.left + mask.left * scale,
        top = imageRect.top + mask.top * scale,
        right = imageRect.left + mask.right * scale,
        bottom = imageRect.top + mask.bottom * scale,
    )
}

internal object RedactionGeometry {
    const val MAX_ZOOM = 8f
    const val DOUBLE_TAP_ZOOM = 3f

    /** The part of [region] inside the image, or null when it covers no pixel. Matches the export. */
    fun clamp(region: IntRect, imageWidth: Int, imageHeight: Int): IntRect? {
        if (imageWidth <= 0 || imageHeight <= 0) return null
        val left = region.left.coerceIn(0, imageWidth)
        val top = region.top.coerceIn(0, imageHeight)
        val right = region.right.coerceIn(0, imageWidth)
        val bottom = region.bottom.coerceIn(0, imageHeight)
        return if (right > left && bottom > top) IntRect(left, top, right, bottom) else null
    }

    /** Masks the export will paint, each keeping its index in the caller's list. */
    fun validMasks(regions: List<IntRect>, imageWidth: Int, imageHeight: Int): List<IndexedValue<IntRect>> =
        regions.withIndex().mapNotNull { (index, region) ->
            clamp(region, imageWidth, imageHeight)?.let { IndexedValue(index, it) }
        }

    /**
     * Pixels touched by a drag between two canvas points. Edges round outwards so the mask never
     * covers less than the finger marked. Drags smaller than [minimumSize] on screen are ignored
     * as accidental; the part of a drag that leaves the image is cut off.
     */
    fun maskFromDrag(viewport: RedactionViewport, start: Offset, end: Offset, minimumSize: Float): IntRect? {
        if (!viewport.isReady) return null
        val image = viewport.imageRect
        val left = minOf(start.x, end.x).coerceIn(image.left, image.right)
        val right = maxOf(start.x, end.x).coerceIn(image.left, image.right)
        val top = minOf(start.y, end.y).coerceIn(image.top, image.bottom)
        val bottom = maxOf(start.y, end.y).coerceIn(image.top, image.bottom)
        if (right - left < minimumSize || bottom - top < minimumSize) return null
        val scale = viewport.scale
        val pixelLeft = floor((left - image.left) / scale).toInt().coerceIn(0, viewport.imageWidth - 1)
        val pixelTop = floor((top - image.top) / scale).toInt().coerceIn(0, viewport.imageHeight - 1)
        return IntRect(
            left = pixelLeft,
            top = pixelTop,
            right = ceil((right - image.left) / scale).toInt().coerceIn(pixelLeft + 1, viewport.imageWidth),
            bottom = ceil((bottom - image.top) / scale).toInt().coerceIn(pixelTop + 1, viewport.imageHeight),
        )
    }

    /**
     * Index of the mask at [point], allowing [tolerance] around small masks. A mask under the
     * finger beats a nearby one; among overlapping masks the smallest wins so none is unreachable.
     */
    fun hitTest(viewport: RedactionViewport, masks: List<IndexedValue<IntRect>>, point: Offset, tolerance: Float): Int? {
        if (!viewport.isReady) return null
        return masks.mapNotNull { mask ->
            val rect = viewport.toCanvas(mask.value)
            val distance = hypot(
                maxOf(0f, rect.left - point.x, point.x - rect.right),
                maxOf(0f, rect.top - point.y, point.y - rect.bottom),
            )
            if (distance <= tolerance) Triple(distance, mask.value.width.toLong() * mask.value.height, mask.index) else null
        }.minWithOrNull(compareBy<Triple<Float, Long, Int>>({ it.first }, { it.second }, { -it.third }))?.third
    }
}
