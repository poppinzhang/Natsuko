package com.poppinzhang.natsuko.ui

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.core.graphics.withTranslation
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.ProcessingProgress
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

internal val MergeStageMargin = 14.dp
internal val MergeStageGutter = 40.dp
private val PlayheadSaver = Saver<Animatable<Float, AnimationVector1D>, Float>({ it.value }, { Animatable(it) })

@Composable
internal fun ImageMergeAnimation(
    stage: MergeStage?,
    animation: MergeAnimationState,
    progress: ProcessingProgress,
    onFinished: (Long) -> Unit,
    onCancel: () -> Unit,
) {
    val open = rememberSaveable(saver = PlayheadSaver) { Animatable(0f) }
    val trace = rememberSaveable(saver = PlayheadSaver) { Animatable(0f) }
    val snap = rememberSaveable(saver = PlayheadSaver) { Animatable(0f) }
    val lapStart = remember { mutableFloatStateOf(Float.NaN) }
    val merged by rememberUpdatedState(animation.phase != MergeAnimationPhase.MERGING)
    val drawable by rememberUpdatedState(stage != null)
    val finish by rememberUpdatedState(onFinished)
    val shimmer = rememberInfiniteTransition(label = "Merge highlight").animateFloat(
        0f, 1f, infiniteRepeatable(tween(MergeMotion.SHIMMER_MS, easing = LinearEasing)), label = "Palette travel",
    )
    LaunchedEffect(animation.runId) {
        // Previews may still be decoding. A merge that finishes before them has nothing to snap.
        snapshotFlow { drawable || merged }.first { it }
        if (drawable) {
            open.animateTo(1f, tween(((1f - open.value) * MergeMotion.OPEN_MS).roundToInt(), easing = LinearEasing))
            trace.animateTo(1f, tween(((1f - trace.value) * MergeMotion.TRACE_MS).roundToInt(), easing = LinearEasing))
            lapStart.floatValue = shimmer.value
            snapshotFlow { merged }.first { it }
            snap.animateTo(1f, tween(((1f - snap.value) * MergeMotion.SNAP_MS).roundToInt(), easing = LinearEasing))
        }
        finish(animation.runId)
    }
    val description = stage?.let { pluralStringResource(R.plurals.merge_animation_description, it.bitmaps.size, it.bitmaps.size) }
        ?: stringResource(R.string.backend_merging_images)
    val complete = stringResource(R.string.backend_merge_complete)
    val bounds = LocalMergeStageBounds.current
    Surface(Modifier.fillMaxSize().testTag("merge-animation-screen")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(vertical = 12.dp)) {
            Spacer(Modifier.weight(0.12f))
            Box(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp).then(bounds.viewport)
                    // The trace stands in for a progress bar, so say what it stands for.
                    .semantics {
                        contentDescription = description
                        liveRegion = LiveRegionMode.Polite
                        if (merged) stateDescription = complete else progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                    }
                    .testTag("merge-animation-stage"),
                contentAlignment = Alignment.Center,
            ) {
                if (stage != null) {
                    MergeAnimationCanvas(stage, bounds.merged, open.asState(), trace.asState(), snap.asState(), shimmer, lapStart)
                } else {
                    CircularProgressIndicator(Modifier.size(34.dp).testTag("merge-animation-loading"), strokeWidth = 3.dp)
                }
            }
            Spacer(Modifier.weight(0.12f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (!merged) {
                        Text(
                            progress.message.asString(), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(onClick = onCancel, modifier = Modifier.testTag("merge-animation-cancel")) {
                    Text(stringResource(R.string.main_cancel))
                }
            }
        }
    }
}

@Composable
private fun MergeAnimationCanvas(
    stage: MergeStage,
    /** Marks the node holding the merged picture, which the result page takes over. */
    modifier: Modifier,
    open: State<Float>,
    trace: State<Float>,
    snap: State<Float>,
    shimmer: State<Float>,
    lapStart: FloatState,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val measures = LocalDensity.current
    // The page transition resizes the stage on every frame, and only measurement sees those sizes:
    // content composed from constraints would stay laid out for the size the stage ends at.
    var fitted by remember(stage) { mutableStateOf<MergeStageLayout?>(null) }
    Spacer(
        Modifier
            .layout { measurable, constraints ->
                val layout = with(measures) {
                    mergeStageLayout(
                        stage.sizes, stage.direction, stage.spacingPx,
                        constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat(),
                        MergeStageMargin.toPx(), MergeStageGutter.toPx(),
                    )
                }
                if (!isLookingAhead) fitted = layout
                // This node occupies exactly the merged picture, the part the result page takes
                // over. The pieces reach beyond it while they are apart.
                val frame = layout.merged.roundToIntRect()
                val placeable = measurable.measure(Constraints.fixed(frame.width.coerceAtLeast(1), frame.height.coerceAtLeast(1)))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(frame.left, frame.top) }
            }
            .then(modifier)
            .testTag("merge-animation-canvas")
            .drawWithCache {
                val layout = fitted ?: return@drawWithCache onDrawBehind {}
                val frame = layout.merged.roundToIntRect()
                val outlines = layout.pieces.map { it.imageIn(it.separated) }
                val gradient = IridescentTrace.sweep(0f, 0f)
                val pixelsPerDp = density
                // Built on first use, after the page transition has stopped resizing the stage.
                // Outlines of one size share a renderer: a grid of equal images needs only one.
                val traces = HashMap<Size, IridescentTrace>()
                val fill = Paint().apply { color = stage.fillColor }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                val target = RectF()
                val rotation = Matrix()
                fun RectF.set(rect: Rect) = set(rect.left, rect.top, rect.right, rect.bottom)
                onDrawBehind {
                    val snapping = snap.value > 0f
                    val apart = if (snapping) MergeMotion.closing(snap.value) else MergeMotion.opening(open.value)
                    val cells = layout.pieces.map { lerp(if (snapping) it.merged else it.previewed, it.separated, apart) }
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        // Pieces are laid out in stage coordinates.
                        native.withTranslation(-frame.left.toFloat(), -frame.top.toFloat()) {
                            // Touching cells are one rectangle: drawn separately they would leave hairline seams.
                            if (apart == 0f) {
                                target.set(if (snapping) layout.merged else layout.previewed)
                                native.drawRect(target, fill)
                            }
                            layout.pieces.forEachIndexed { index, piece ->
                                if (apart != 0f) {
                                    target.set(cells[index])
                                    native.drawRect(target, fill)
                                }
                                piece.imageIn(cells[index])?.let {
                                    target.set(it)
                                    native.drawBitmap(stage.bitmaps[index], null, target, paint)
                                }
                            }
                            val alpha = MergeMotion.traceAlpha(snap.value)
                            if (trace.value > 0f && alpha > 0f) {
                                rotation.setRotate(-135f + 360f * shimmer.value)
                                val flash = MergeMotion.impactFlash(snap.value)
                                val lap = if (lapStart.floatValue.isNaN()) 0f else MergeMotion.lap(shimmer.value, lapStart.floatValue)
                                layout.pieces.forEachIndexed { index, piece ->
                                    val outline = outlines[index] ?: return@forEachIndexed
                                    val center = checkNotNull(piece.imageIn(cells[index])).center
                                    val renderer = traces.getOrPut(outline.size) {
                                        val path = Path().apply {
                                            moveTo(-outline.width / 2, -outline.height / 2)
                                            lineTo(outline.width / 2, -outline.height / 2)
                                            lineTo(outline.width / 2, outline.height / 2)
                                            lineTo(-outline.width / 2, outline.height / 2)
                                            close()
                                        }
                                        IridescentTrace(path, pixelsPerDp, outline.minDimension, gradient)
                                    }
                                    native.withTranslation(center.x, center.y) {
                                        renderer.draw(
                                            native, MergeMotion.traceProgress(trace.value, index, stage.bitmaps.size), alpha, flash, dark, rotation,
                                        )
                                        // While the merge is still running, a spark keeps circling the finished outline.
                                        renderer.draw(native, lap, alpha * MergeMotion.cometAlpha(lap), 0f, dark, rotation)
                                    }
                                }
                            }
                        }
                    }
                }
            },
    )
}
