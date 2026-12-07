package com.poppinzhang.natsuko.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.OutputArtifact

private const val WATERMARK_SINGLE_DECODE_PX = 1440
private const val WATERMARK_TILE_DECODE_PX = 512
private const val WATERMARK_MIN_DECODE_PX = 32

/** The watermarked output on the result page: one fitted photo, or a mosaic of the whole batch. */
@Composable
internal fun WatermarkResultGallery(outputs: List<OutputArtifact>) {
    if (outputs.isEmpty()) return
    val windowHeight = LocalWindowInfo.current.containerDpSize.height.takeIf { it > 0.dp } ?: 800.dp
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("watermark-result-gallery"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (outputs.size == 1) {
                WatermarkedPhoto(outputs.first(), maxWidth, windowHeight)
            } else {
                WatermarkedMosaic(outputs, maxWidth, windowHeight)
            }
        }
    }
}

@Composable
private fun WatermarkedPhoto(output: OutputArtifact, containerWidth: Dp, windowHeight: Dp) {
    val padding = 10.dp
    val contentWidth = (containerWidth - padding * 2).coerceAtLeast(1.dp)
    val maxHeight = minOf(contentWidth * 0.9f, windowHeight * 0.45f, 380.dp)
        .coerceAtLeast(minOf(140.dp, contentWidth))
    val density = LocalDensity.current
    val maxWidthPx = with(density) { contentWidth.roundToPx().coerceIn(WATERMARK_MIN_DECODE_PX, WATERMARK_SINGLE_DECODE_PX) }
    val maxHeightPx = with(density) { maxHeight.roundToPx().coerceIn(WATERMARK_MIN_DECODE_PX, WATERMARK_SINGLE_DECODE_PX) }

    val state = rememberOutputThumbnail(output.file, maxWidthPx, maxHeightPx, lowRam = false)
    val loaded = (state as? OutputThumbnail.Loaded)?.bitmap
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
            .testTag("watermark-result-gallery-single"),
        contentAlignment = Alignment.Center,
    ) {
        WatermarkedThumbnail(output, index = 0, state, ContentScale.Fit, showLoading = true, 24.dp, imageModifier)
    }
}

@Composable
private fun WatermarkedMosaic(outputs: List<OutputArtifact>, containerWidth: Dp, windowHeight: Dp) {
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
    val maxMosaicHeight = minOf(innerWidth, windowHeight * 0.55f, 380.dp).coerceAtLeast(160.dp)
    val tileHeight = minOf(tileWidth, ((maxMosaicHeight - gutter * (rows - 1)) / rows).coerceAtLeast(16.dp))

    val density = LocalDensity.current
    val decodeWidthPx = with(density) { tileWidth.roundToPx().coerceIn(WATERMARK_MIN_DECODE_PX, WATERMARK_TILE_DECODE_PX) }
    val decodeHeightPx = with(density) { tileHeight.roundToPx().coerceIn(WATERMARK_MIN_DECODE_PX, WATERMARK_TILE_DECODE_PX) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(padding).testTag("watermark-result-gallery-grid"),
        verticalArrangement = Arrangement.spacedBy(gutter),
    ) {
        for (row in 0 until rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                for (column in 0 until columns) {
                    val index = row * columns + column
                    if (index < outputs.size) {
                        val output = outputs[index]
                        val state = rememberOutputThumbnail(output.file, decodeWidthPx, decodeHeightPx, lowRam = true)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(tileHeight)
                                .clip(tileShape)
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .testTag("watermark-result-gallery-tile-$index"),
                            contentAlignment = Alignment.Center,
                        ) {
                            WatermarkedThumbnail(output, index, state, ContentScale.Crop, showLoading = false, 16.dp, Modifier.fillMaxSize())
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
private fun WatermarkedThumbnail(
    output: OutputArtifact,
    index: Int,
    state: OutputThumbnail,
    contentScale: ContentScale,
    showLoading: Boolean,
    failedIconSize: Dp,
    modifier: Modifier = Modifier,
) {
    when (state) {
        OutputThumbnail.Loading -> if (showLoading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        OutputThumbnail.Failed -> Icon(
            Icons.Outlined.Close,
            contentDescription = stringResource(R.string.main_preview_unavailable),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(failedIconSize).testTag("watermark-result-gallery-unavailable-$index"),
        )
        is OutputThumbnail.Loaded -> Image(
            bitmap = remember(state.bitmap) { state.bitmap.asImageBitmap() },
            contentDescription = stringResource(R.string.main_image_description, index + 1, output.label.asString()),
            contentScale = contentScale,
            modifier = modifier.testTag("watermark-result-gallery-image-$index"),
        )
    }
}
