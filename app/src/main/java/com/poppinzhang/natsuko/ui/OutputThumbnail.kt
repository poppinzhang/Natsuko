package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.runtime.*
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private val ThumbnailDecodeDispatcher = Dispatchers.IO.limitedParallelism(3)

internal sealed interface OutputThumbnail {
    data object Loading : OutputThumbnail
    data object Failed : OutputThumbnail
    data class Loaded(val bitmap: Bitmap) : OutputThumbnail
}

@Composable
internal fun rememberOutputThumbnail(file: File, maxWidthPx: Int, maxHeightPx: Int, lowRam: Boolean): OutputThumbnail {
    val path = file.absolutePath
    var state by remember(path, maxWidthPx, maxHeightPx, lowRam) { mutableStateOf<OutputThumbnail>(OutputThumbnail.Loading) }
    LaunchedEffect(path, maxWidthPx, maxHeightPx, lowRam) {
        var unpublished: Bitmap? = null
        try {
            val decoded = withContext(ThumbnailDecodeDispatcher) {
                ensureActive()
                decodeOutputThumbnail(file, maxWidthPx, maxHeightPx, lowRam)?.also { unpublished = it }
            }
            ensureActive()
            state = if (decoded != null) OutputThumbnail.Loaded(decoded) else OutputThumbnail.Failed
            unpublished = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            unpublished?.takeUnless { it.isRecycled }?.recycle()
        }
    }
    return state
}

internal fun thumbnailTargetSize(sourceWidth: Int, sourceHeight: Int, maxWidthPx: Int, maxHeightPx: Int): Pair<Int, Int> {
    require(sourceWidth > 0 && sourceHeight > 0 && maxWidthPx > 0 && maxHeightPx > 0)
    if (sourceWidth <= maxWidthPx && sourceHeight <= maxHeightPx) return sourceWidth to sourceHeight
    val scale = minOf(maxWidthPx.toDouble() / sourceWidth, maxHeightPx.toDouble() / sourceHeight)
    return (sourceWidth * scale).roundToInt().coerceIn(1, maxWidthPx) to
        (sourceHeight * scale).roundToInt().coerceIn(1, maxHeightPx)
}

internal fun decodeOutputThumbnail(file: File, maxWidthPx: Int, maxHeightPx: Int, lowRam: Boolean): Bitmap? {
    if (maxWidthPx <= 0 || maxHeightPx <= 0 || !file.isFile || file.length() <= 0L) return null
    return try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            check(info.size.width > 0 && info.size.height > 0)
            val (w, h) = thumbnailTargetSize(info.size.width, info.size.height, maxWidthPx, maxHeightPx)
            if (w != info.size.width || h != info.size.height) decoder.setTargetSize(w, h)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.memorySizePolicy =
                if (lowRam) ImageDecoder.MEMORY_POLICY_LOW_RAM else ImageDecoder.MEMORY_POLICY_DEFAULT
        }
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}
