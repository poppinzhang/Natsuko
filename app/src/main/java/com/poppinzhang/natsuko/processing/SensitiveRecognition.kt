package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Rect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A failed stage leaves the other stage's suggestions available for manual review. */
data class SensitiveRecognition(val regions: List<Rect>, val textFailed: Boolean = false, val visualsFailed: Boolean = false)

internal suspend fun recognizeSensitiveRegions(
    bitmap: Bitmap,
    detectText: suspend (Bitmap) -> List<Rect>,
    detectVisuals: suspend (Bitmap) -> VisualDetection = ::detectSensitiveVisuals,
): SensitiveRecognition {
    suspend fun <T> runStage(detector: suspend (Bitmap) -> T): T? {
        currentCoroutineContext().ensureActive()
        return try {
            detector(bitmap)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } catch (_: LinkageError) {
            null // A native backend could not initialize.
        } catch (_: OutOfMemoryError) {
            null
        }
    }
    // Run sequentially to bound peak memory on large images.
    val text = runStage(detectText)
    val visuals = runStage(detectVisuals)
    currentCoroutineContext().ensureActive()
    val regions = (text.orEmpty() + visuals?.regions.orEmpty())
        .mapNotNull { SensitiveRedactionProcessor.clamp(it, bitmap) }.distinct()
    return SensitiveRecognition(regions, textFailed = text == null, visualsFailed = visuals == null || visuals.incomplete)
}
