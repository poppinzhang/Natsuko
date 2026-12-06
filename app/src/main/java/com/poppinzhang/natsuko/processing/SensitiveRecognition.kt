package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Rect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A failed stage leaves the other stage's suggestions available for manual review. */
data class SensitiveRecognition(val regions: List<Rect>, val textFailed: Boolean = false, val visualsFailed: Boolean = false)

internal data class TextDetection(val regions: List<Rect>, val incomplete: Boolean = false)

internal inline fun <T : Any> tryDetection(block: () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
} catch (_: LinkageError) {
    null
} catch (_: OutOfMemoryError) {
    null
}

internal suspend fun recognizeSensitiveRegions(
    bitmap: Bitmap,
    detectText: suspend (Bitmap) -> TextDetection,
    detectVisuals: suspend (Bitmap) -> VisualDetection = ::detectSensitiveVisuals,
): SensitiveRecognition {
    // Run sequentially to bound peak memory on large images.
    currentCoroutineContext().ensureActive()
    val text = tryDetection { detectText(bitmap) }
    currentCoroutineContext().ensureActive()
    val visuals = tryDetection { detectVisuals(bitmap) }
    currentCoroutineContext().ensureActive()
    val visualBoxes = visuals?.regions.orEmpty().mapNotNull { SensitiveRedactionProcessor.clamp(it, bitmap) }
    val regions = buildList {
        for (region in text?.regions.orEmpty()) {
            val box = SensitiveRedactionProcessor.clamp(region, bitmap) ?: continue
            // A name within a chat nickname is already covered. Allow for rounding the two
            // detectors' pixel coordinates and preserve the outermost edge of either box.
            val containing = visualBoxes.firstOrNull { visual ->
                Rect.intersects(visual, box) && visual.left - 2 <= box.left && visual.top - 2 <= box.top &&
                    visual.right + 2 >= box.right && visual.bottom + 2 >= box.bottom
            }
            if (containing == null) add(box) else containing.union(box)
        }
        addAll(visualBoxes)
    }.distinct()
    return SensitiveRecognition(regions, textFailed = text == null || text.incomplete, visualsFailed = visuals == null || visuals.incomplete)
}
