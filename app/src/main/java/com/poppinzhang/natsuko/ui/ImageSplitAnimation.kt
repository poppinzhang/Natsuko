package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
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
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.ProcessingProgress
import com.poppinzhang.natsuko.model.SplitDirection
import com.poppinzhang.natsuko.processing.SplitPlan
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt

internal val SplitStageMargin = 16.dp
internal val SplitStageGutter = 14.dp
private val PlayheadSaver = Saver<Animatable<Float, AnimationVector1D>, Float>({ it.value }, { Animatable(it) })

@Composable
internal fun ImageSplitAnimation(
    split: ImageSplitState,
    animation: SplitAnimationState,
    progress: ProcessingProgress,
    onFinished: (Long) -> Unit,
    onCancel: () -> Unit,
) {
    val preview = checkNotNull(split.preview)
    val plan = checkNotNull(split.plan)
    val trace = rememberSaveable(saver = PlayheadSaver) { Animatable(0f) }
    val snap = rememberSaveable(saver = PlayheadSaver) { Animatable(0f) }
    val exported by rememberUpdatedState(animation.phase != SplitAnimationPhase.EXPORTING)
    val finish by rememberUpdatedState(onFinished)
    LaunchedEffect(animation.runId) {
        trace.animateTo(1f, tween(((1f - trace.value) * SplitMotion.TRACE_MS).roundToInt(), easing = LinearEasing))
        snapshotFlow { exported }.first { it }
        snap.animateTo(1f, tween(((1f - snap.value) * SplitMotion.SNAP_MS).roundToInt(), easing = LinearEasing))
        finish(animation.runId)
    }
    val shimmer = rememberInfiniteTransition(label = "Split highlight").animateFloat(
        0f, 1f, infiniteRepeatable(tween(SplitMotion.SHIMMER_MS, easing = LinearEasing)), label = "Palette travel",
    )
    Surface(Modifier.fillMaxSize().testTag("split-animation-screen")) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(vertical = 12.dp)) {
            Spacer(Modifier.weight(0.35f))
            SplitAnimationCanvas(
                preview, plan, trace.asState(), snap.asState(), shimmer,
                Modifier.fillMaxWidth().weight(1f).then(LocalSplitStageBounds.current),
            )
            Spacer(Modifier.weight(0.35f))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (!exported) {
                        Text(
                            progress.message.asString(), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TextButton(onClick = onCancel, modifier = Modifier.testTag("split-animation-cancel")) {
                    Text(stringResource(R.string.main_cancel))
                }
            }
        }
    }
}

@Composable
private fun SplitAnimationCanvas(
    preview: Bitmap,
    plan: SplitPlan,
    trace: State<Float>,
    snap: State<Float>,
    shimmer: State<Float>,
    modifier: Modifier,
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val description = stringResource(R.string.split_diagram_description, plan.sourceWidth, plan.sourceHeight, plan.parts)
    Spacer(
        modifier
            .semantics { contentDescription = description }
            .testTag("split-animation-canvas")
            .drawWithCache {
                val layout = splitStageLayout(plan, size.width, size.height, SplitStageMargin.toPx(), SplitStageGutter.toPx())
                val image = layout.image
                val verticalLine = plan.direction == SplitDirection.HORIZONTAL
                val length = if (verticalLine) image.height else image.width
                val dx = if (verticalLine) 0f else length
                val dy = if (verticalLine) length else 0f
                val gradient = IridescentTrace.linear(dx, dy)
                val lines = plan.dividers.map { divider ->
                    val fraction = (divider.center / plan.axisLength).toFloat()
                    val x = image.left + if (verticalLine) image.width * fraction else 0f
                    val y = image.top + if (verticalLine) 0f else image.height * fraction
                    val path = Path().apply {
                        moveTo(x, y)
                        lineTo(x + dx, y + dy)
                    }
                    IridescentTrace(path, density, minOf(image.width, image.height), gradient)
                }
                val matrix = Matrix()
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                val sourceRects = plan.slices.map { splitPreviewSourceRect(it, plan, preview) }
                val target = RectF()
                onDrawBehind {
                    drawIntoCanvas { canvas ->
                        val native = canvas.nativeCanvas
                        if (snap.value == 0f) {
                            target.set(image.left, image.top, image.right, image.bottom)
                            native.drawBitmap(preview, null, target, paint)
                            matrix.setTranslate(image.left + dx * shimmer.value, image.top + dy * shimmer.value)
                            lines.forEachIndexed { index, line ->
                                val reveal = SplitMotion.lineProgress(trace.value, index, plan)
                                line.draw(native, reveal, 1f, 0f, dark, matrix)
                            }
                        } else {
                            val separation = SplitMotion.separation(snap.value)
                            layout.pieces.forEachIndexed { index, piece ->
                                val rect = lerp(piece.joined, piece.separated, separation)
                                target.set(rect.left, rect.top, rect.right, rect.bottom)
                                native.drawBitmap(preview, sourceRects[index], target, paint)
                            }
                        }
                    }
                }
            },
    )
}
