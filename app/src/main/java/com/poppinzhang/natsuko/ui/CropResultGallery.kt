package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.OutputArtifact
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val SINGLE_MAX_DECODE_PX = 1440
private const val TILE_MAX_DECODE_PX = 512
private const val MIN_DECODE_PX = 32

private val CropDecodeDispatcher = Dispatchers.IO.limitedParallelism(3)

private sealed interface CropBitmapState {
    data object Loading : CropBitmapState
    data object Failed : CropBitmapState
    data class Loaded(val bitmap: Bitmap) : CropBitmapState
}

@Composable
internal fun CropResultGallery(outputs: List<OutputArtifact>) {
    if (outputs.isEmpty()) return
    val screenHeight = LocalConfiguration.current.screenHeightDp.takeIf { it > 0 }?.dp ?: 800.dp
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("crop-result-gallery"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val viewportHeight = if (constraints.hasBoundedHeight) maxHeight else screenHeight
            if (outputs.size == 1) {
                SingleCropPhoto(outputs.first(), maxWidth, viewportHeight)
            } else {
                MultiCropMosaic(outputs, maxWidth, viewportHeight)
            }
        }
    }
}

@Composable
private fun SingleCropPhoto(output: OutputArtifact, containerWidth: Dp, viewportHeight: Dp) {
    val padding = 10.dp
    val contentWidth = (containerWidth - padding * 2).coerceAtLeast(1.dp)
    val maxHeight = minOf(contentWidth * 0.9f, viewportHeight * 0.45f, 380.dp)
        .coerceAtLeast(minOf(140.dp, contentWidth))
    val density = LocalDensity.current
    val maxWidthPx = with(density) { contentWidth.roundToPx().coerceIn(MIN_DECODE_PX, SINGLE_MAX_DECODE_PX) }
    val maxHeightPx = with(density) { maxHeight.roundToPx().coerceIn(MIN_DECODE_PX, SINGLE_MAX_DECODE_PX) }

    val state = rememberDecodedCropBitmap(output.file, maxWidthPx, maxHeightPx, lowRam = false)
    val loaded = (state as? CropBitmapState.Loaded)?.bitmap
    val aspect = loaded?.let { (it.width.toFloat() / it.height.coerceAtLeast(1)).coerceIn(0.05f, 20f) }
    val stageHeight = if (aspect != null) {
        (contentWidth / aspect).coerceIn(minOf(96.dp, maxHeight), maxHeight)
    } else {
        minOf(contentWidth * 0.6f, maxHeight)
    }
    val imageModifier = if (aspect != null) {
        Modifier.aspectRatio(aspect, matchHeightConstraintsFirst = contentWidth / aspect > stageHeight)
    } else {
        Modifier.fillMaxSize()
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(padding)
            .height(stageHeight)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .testTag("crop-result-gallery-single"),
        contentAlignment = Alignment.Center,
    ) {
        CropBitmapContent(output, index = 0, state, ContentScale.Fit, showLoading = true, 24.dp, imageModifier)
    }
}

@Composable
private fun MultiCropMosaic(outputs: List<OutputArtifact>, containerWidth: Dp, viewportHeight: Dp) {
    val columns = cropGalleryColumns(outputs.size)
    val rows = (outputs.size + columns - 1) / columns
    val padding = if (columns >= 8) 6.dp else 8.dp
    val gutter = when {
        columns >= 8 -> 2.dp
        columns >= 5 -> 3.dp
        else -> 5.dp
    }
    val tileShape = RoundedCornerShape(if (columns >= 8) 3.dp else if (columns >= 5) 6.dp else 10.dp)
    val innerWidth = (containerWidth - padding * 2).coerceAtLeast(1.dp)
    val tileWidth = ((innerWidth - gutter * (columns - 1)) / columns).coerceAtLeast(1.dp)
    val maxMosaicHeight = minOf(innerWidth, viewportHeight * 0.55f, 380.dp).coerceAtLeast(160.dp)
    val tileHeight = minOf(tileWidth, ((maxMosaicHeight - gutter * (rows - 1)) / rows).coerceAtLeast(16.dp))

    val density = LocalDensity.current
    val decodeWidthPx = with(density) { tileWidth.roundToPx().coerceIn(MIN_DECODE_PX, TILE_MAX_DECODE_PX) }
    val decodeHeightPx = with(density) { tileHeight.roundToPx().coerceIn(MIN_DECODE_PX, TILE_MAX_DECODE_PX) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(padding).testTag("crop-result-gallery-grid"),
        verticalArrangement = Arrangement.spacedBy(gutter),
    ) {
        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                for (col in 0 until columns) {
                    val index = row * columns + col
                    if (index < outputs.size) {
                        val output = outputs[index]
                        val state = rememberDecodedCropBitmap(output.file, decodeWidthPx, decodeHeightPx, lowRam = true)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(tileHeight)
                                .clip(tileShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .testTag("crop-result-gallery-tile-$index"),
                            contentAlignment = Alignment.Center,
                        ) {
                            CropBitmapContent(output, index, state, ContentScale.Crop, showLoading = false, 16.dp, Modifier.fillMaxSize())
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CropBitmapContent(
    output: OutputArtifact,
    index: Int,
    state: CropBitmapState,
    contentScale: ContentScale,
    showLoading: Boolean,
    failedIconSize: Dp,
    modifier: Modifier = Modifier,
) {
    when (state) {
        CropBitmapState.Loading -> if (showLoading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        CropBitmapState.Failed -> Icon(
            Icons.Outlined.Close,
            contentDescription = stringResource(R.string.main_preview_unavailable),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(failedIconSize).testTag("crop-result-gallery-unavailable-$index"),
        )
        is CropBitmapState.Loaded -> Image(
            bitmap = remember(state.bitmap) { state.bitmap.asImageBitmap() },
            contentDescription = stringResource(R.string.main_image_description, index + 1, output.label.asString()),
            contentScale = contentScale,
            modifier = modifier.testTag("crop-result-gallery-image-$index"),
        )
    }
}

@Composable
private fun rememberDecodedCropBitmap(file: File, maxWidthPx: Int, maxHeightPx: Int, lowRam: Boolean): CropBitmapState {
    val path = file.absolutePath
    var state by remember(path, maxWidthPx, maxHeightPx, lowRam) { mutableStateOf<CropBitmapState>(CropBitmapState.Loading) }
    LaunchedEffect(path, maxWidthPx, maxHeightPx, lowRam) {
        var unpublished: Bitmap? = null
        try {
            val decoded = withContext(CropDecodeDispatcher) {
                ensureActive()
                decodeCropOutputBitmap(file, maxWidthPx, maxHeightPx, lowRam)?.also { unpublished = it }
            }
            ensureActive()
            state = if (decoded != null) CropBitmapState.Loaded(decoded) else CropBitmapState.Failed
            unpublished = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            unpublished?.takeUnless { it.isRecycled }?.recycle()
        }
    }
    return state
}

internal fun cropGalleryColumns(count: Int): Int {
    require(count > 0)
    return if (count == 3) 3 else ceil(sqrt(count.toDouble())).toInt()
}

internal fun cropDecodeTargetSize(sourceWidth: Int, sourceHeight: Int, maxWidthPx: Int, maxHeightPx: Int): Pair<Int, Int> {
    require(sourceWidth > 0 && sourceHeight > 0 && maxWidthPx > 0 && maxHeightPx > 0)
    if (sourceWidth <= maxWidthPx && sourceHeight <= maxHeightPx) return sourceWidth to sourceHeight
    val scale = minOf(maxWidthPx.toDouble() / sourceWidth, maxHeightPx.toDouble() / sourceHeight)
    return (sourceWidth * scale).roundToInt().coerceIn(1, maxWidthPx) to
        (sourceHeight * scale).roundToInt().coerceIn(1, maxHeightPx)
}

internal fun decodeCropOutputBitmap(file: File, maxWidthPx: Int, maxHeightPx: Int, lowRam: Boolean): Bitmap? {
    if (maxWidthPx <= 0 || maxHeightPx <= 0 || !file.isFile || file.length() <= 0L) return null
    return try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            check(info.size.width > 0 && info.size.height > 0)
            val (w, h) = cropDecodeTargetSize(info.size.width, info.size.height, maxWidthPx, maxHeightPx)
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
