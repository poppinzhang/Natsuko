package com.poppinzhang.natsuko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.processing.MergeLayout
import kotlin.math.roundToInt

private const val MAX_DECODE_PX = 1440

/** The merged image, fitted under the result heading where the merge animation leaves it. */
@Composable
internal fun MergeResultGallery(output: OutputArtifact, stage: MergeStage?) {
    val density = LocalDensity.current
    val heightLimit = (LocalWindowInfo.current.containerDpSize.height * 0.36f).coerceIn(96.dp, 360.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Decode once for the settled size. Shared bounds remeasure the image during the transition.
        val thumbnail = with(density) {
            rememberOutputThumbnail(
                output.file, maxWidth.roundToPx().coerceIn(1, MAX_DECODE_PX), heightLimit.roundToPx().coerceIn(1, MAX_DECODE_PX),
                lowRam = false,
            )
        }
        val loaded = (thumbnail as? OutputThumbnail.Loaded)?.bitmap
        val aspect = remember(stage, loaded) {
            when {
                loaded != null -> loaded.width.toFloat() / loaded.height
                stage != null -> MergeLayout.calculate(stage.sizes, stage.direction, stage.spacingPx).let { it.width.toFloat() / it.height }
                else -> 1.6f
            }
        }
        Box(
            Modifier.fillMaxWidth().height((maxWidth / aspect).coerceIn(64.dp, heightLimit))
                .then(LocalMergeStageBounds.current.merged).testTag("merge-result-gallery"),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loaded != null -> Image(
                    remember(loaded) { loaded.asImageBitmap() },
                    stringResource(R.string.main_image_description, 1, output.label.asString()),
                    Modifier.fillMaxSize().testTag("merge-result-image"),
                    contentScale = ContentScale.Fit,
                )
                // Until the PNG is decoded, keep the picture the animation ended on.
                stage != null -> MergedPlaceholder(stage)
                thumbnail == OutputThumbnail.Failed -> Icon(
                    Icons.Outlined.Close, stringResource(R.string.main_preview_unavailable),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
            }
        }
    }
}

@Composable
private fun MergedPlaceholder(stage: MergeStage) {
    val images = remember(stage) { stage.bitmaps.map { it.asImageBitmap() } }
    Canvas(Modifier.fillMaxSize()) {
        val layout = mergeStageLayout(stage.sizes, stage.direction, stage.spacingPx, size.width, size.height, 0f, 0f)
        drawRect(Color(stage.fillColor), layout.previewed.topLeft, layout.previewed.size)
        layout.pieces.forEachIndexed { index, piece ->
            val image = piece.image ?: return@forEachIndexed
            // Round the edges, not the size: touching images then share a pixel edge and leave no slit.
            val left = image.left.roundToInt()
            val top = image.top.roundToInt()
            drawImage(
                images[index], dstOffset = IntOffset(left, top),
                dstSize = IntSize(image.right.roundToInt() - left, image.bottom.roundToInt() - top),
            )
        }
    }
}
