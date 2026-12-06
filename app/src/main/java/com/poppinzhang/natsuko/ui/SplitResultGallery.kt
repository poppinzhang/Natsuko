package com.poppinzhang.natsuko.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.OutputArtifact
import kotlin.math.roundToInt

@Composable
internal fun SplitResultGallery(split: ImageSplitState, outputs: List<OutputArtifact>) {
    val plan = checkNotNull(split.plan)
    val preview = checkNotNull(split.preview)
    val placeholder = remember(preview) { preview.asImageBitmap() }
    val density = LocalDensity.current
    val heightLimit = (LocalWindowInfo.current.containerDpSize.height * 0.36f).coerceIn(96.dp, 360.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = (maxWidth * (plan.sourceHeight.toFloat() / plan.sourceWidth) + SplitStageMargin * 2)
            .coerceIn(64.dp, heightLimit)
        // Decode for the settled gallery size. Shared bounds remeasure the visible tiles during the transition.
        val finalLayout = remember(plan, maxWidth, height, density) {
            with(density) {
                splitStageLayout(plan, maxWidth.toPx(), height.toPx(), SplitStageMargin.toPx(), SplitStageGutter.toPx())
            }
        }
        Layout(
            modifier = Modifier.fillMaxWidth().height(height).then(LocalSplitStageBounds.current).testTag("split-result-gallery"),
            content = {
                outputs.forEachIndexed { index, output ->
                    val settled = finalLayout.pieces[index].separated
                    when (val thumbnail = rememberOutputThumbnail(
                        output.file, settled.width.roundToInt().coerceIn(1, 1280),
                        settled.height.roundToInt().coerceIn(1, 1280), lowRam = false,
                    )) {
                        OutputThumbnail.Loading -> {
                            val src = remember(plan, index, preview) { splitPreviewSourceRect(plan.slices[index], plan, preview) }
                            Canvas(Modifier) {
                                drawImage(
                                    placeholder, IntOffset(src.left, src.top), IntSize(src.width(), src.height()),
                                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                )
                            }
                        }
                        OutputThumbnail.Failed -> Icon(Icons.Outlined.Close, stringResource(R.string.main_preview_unavailable))
                        is OutputThumbnail.Loaded -> Image(
                            remember(thumbnail.bitmap) { thumbnail.bitmap.asImageBitmap() },
                            stringResource(R.string.main_image_description, index + 1, output.label.asString()),
                            Modifier.testTag("split-result-piece-$index"),
                            contentScale = ContentScale.FillBounds,
                        )
                    }
                }
            },
        ) { children, bounds ->
            val stage = splitStageLayout(plan, bounds.maxWidth.toFloat(), bounds.maxHeight.toFloat(), SplitStageMargin.toPx(), SplitStageGutter.toPx())
            val tiles = children.mapIndexed { index, child ->
                val rect = stage.pieces[index].separated
                val width = (rect.right.roundToInt() - rect.left.roundToInt()).coerceAtLeast(1)
                val tileHeight = (rect.bottom.roundToInt() - rect.top.roundToInt()).coerceAtLeast(1)
                child.measure(Constraints.fixed(width, tileHeight))
            }
            layout(bounds.maxWidth, bounds.maxHeight) {
                tiles.forEachIndexed { index, tile ->
                    val rect = stage.pieces[index].separated
                    tile.place(rect.left.roundToInt(), rect.top.roundToInt())
                }
            }
        }
    }
}
