package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.Paint as BitmapPaint
import android.graphics.Rect as BitmapRect
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Shader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Space kept around the fitted image so its edges stay reachable by a drag. */
internal val RedactionCanvasMargin = 16.dp

private val MaskHighlight = Color(0xFF9C6BFF)
private const val LivePreviewLongSide = 128
private const val SynchronousMaskPixels = 512 * 512
// Limit peak memory when several large regions need a full-quality preview.
private val maskDispatcher = Dispatchers.Default.limitedParallelism(1)

private class RedactionCanvasInputs(
    val masks: List<IndexedValue<IntRect>>,
    val selectedIndex: Int?,
    val onSelect: (Int?) -> Unit,
    val onDraw: (IntRect, RedactionStrokeDirection) -> Unit,
)

/**
 * Shows the whole image with each mask in the chosen export style. One finger drags
 * out a new mask and taps select; two fingers zoom and move the view, so inspecting details never
 * draws. Outlines are review-only and stay inside the masks, leaving every other pixel as saved.
 */
@Composable
internal fun RedactionCanvas(
    bitmap: Bitmap,
    masks: List<IndexedValue<IntRect>>,
    selectedIndex: Int?,
    onSelect: (Int?) -> Unit,
    onDraw: (IntRect, RedactionStrokeDirection) -> Unit,
    onRemove: (Int) -> Unit,
    style: RedactionStyleRenderer,
    motionController: RedactionMotionController<RedactionStyleRenderer>,
    motionTick: MutableLongState,
    animationsEnabled: () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(bitmap) { mutableFloatStateOf(1f) }
    var pan by remember(bitmap) { mutableStateOf(Offset.Zero) }
    var drag by remember(bitmap) { mutableStateOf<Pair<Offset, Offset>?>(null) }
    val margin = with(density) { RedactionCanvasMargin.toPx() }
    val minimumMask = with(density) { 8.dp.toPx() }
    val tapTolerance = with(density) { 12.dp.toPx() }
    val doubleTapSlop = with(density) { 48.dp.toPx() }
    val inputs by rememberUpdatedState(RedactionCanvasInputs(masks, selectedIndex, onSelect, onDraw))

    fun currentViewport() = RedactionViewport(
        bitmap.width, bitmap.height, canvasSize.width.toFloat(), canvasSize.height.toFloat(), margin, zoom, pan,
    )

    // Restart with the view state: a new image creates new zoom and pan holders.
    val gestures = Modifier.pointerInput(bitmap, density) {
        var lastTapTime: Long? = null
        var lastTapPosition = Offset.Zero
        var selectionBeforeLastTap: Int? = null
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var position = down.position
            var time = down.uptimeMillis
            var drawing = false
            var transformed = false
            var cancelled = false
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    event.changes.firstOrNull { it.id == down.id }?.let {
                        position = it.position
                        time = it.uptimeMillis
                    }
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) {
                        // A gesture the system took over, such as a back swipe, ends with a consumed release.
                        cancelled = event.changes.any { it.isConsumed }
                        break
                    }
                    if (pressed.size > 1 || transformed) {
                        // A second finger turns the gesture into viewing zoom and discards the drag.
                        drawing = false
                        drag = null
                        transformed = true
                        if (pressed.size > 1) {
                            val view = currentViewport()
                            val newZoom = (view.zoom * event.calculateZoom()).coerceIn(1f, RedactionGeometry.MAX_ZOOM)
                            pan = view.panForZoom(event.calculateCentroid(useCurrent = true), newZoom, event.calculatePan())
                            zoom = newZoom
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        continue
                    }
                    if (!drawing && (position - down.position).getDistance() > viewConfiguration.touchSlop) drawing = true
                    if (drawing) {
                        drag = down.position to position
                        pressed.first().consume()
                    }
                }
                val current = inputs
                val view = currentViewport()
                val tappedAt = lastTapTime
                when {
                    cancelled || transformed -> Unit
                    drawing -> RedactionGeometry.maskFromDrag(view, down.position, position, minimumMask)?.let {
                        current.onDraw(it, RedactionStrokeDirection.fromDrag(down.position, position))
                    }
                    tappedAt != null && time - tappedAt <= viewConfiguration.doubleTapTimeoutMillis &&
                        (down.position - lastTapPosition).getDistance() <= doubleTapSlop -> {
                        // The first tap of a double tap already changed the selection; put it back.
                        current.onSelect(selectionBeforeLastTap)
                        lastTapTime = null
                        if (view.zoom > 1f) {
                            zoom = 1f
                            pan = Offset.Zero
                        } else {
                            pan = view.panForZoom(down.position, RedactionGeometry.DOUBLE_TAP_ZOOM)
                            zoom = RedactionGeometry.DOUBLE_TAP_ZOOM
                        }
                    }
                    else -> {
                        selectionBeforeLastTap = current.selectedIndex
                        lastTapTime = time
                        lastTapPosition = down.position
                        val hit = RedactionGeometry.hitTest(view, current.masks, down.position, tapTolerance)
                        current.onSelect(hit.takeIf { it != current.selectedIndex })
                    }
                }
            } finally {
                drag = null
            }
        }
    }

    val viewport = remember(bitmap, canvasSize, margin, zoom, pan) { currentViewport() }
    val checkerShader = rememberRedactionChecker()
    val checker = remember(checkerShader) { ShaderBrush(checkerShader) }
    val drawer = remember(checkerShader) { RedactionMotionDrawer(checkerShader) }
    val bitmapPaint = remember { BitmapPaint(BitmapPaint.FILTER_BITMAP_FLAG) }

    // Only changes in membership need composition (including disposal of the last filtered exit).
    // All intermediate ticks invalidate the draw pass alone.
    val motionMembership by remember(motionController) {
        derivedStateOf {
            motionTick.longValue
            motionController.membershipRevision
        }
    }
    val hasActiveMotions by remember(motionController) {
        derivedStateOf {
            motionTick.longValue
            motionController.hasActiveMotions
        }
    }
    val enabled by rememberUpdatedState(animationsEnabled)
    LaunchedEffect(bitmap, hasActiveMotions, motionController.clockRunId) {
        val durationScale = coroutineContext[MotionDurationScale]
        fun scale() = if (enabled()) durationScale?.scaleFactor ?: 1f else 0f
        while (motionController.hasActiveMotions) {
            if (scale() <= 0f) {
                motionController.advanceFrame(0L, 0f)
                motionTick.longValue++
                break
            }
            withFrameNanos { time ->
                motionController.advanceFrame(time, scale())
                motionTick.longValue++
            }
        }
    }

    val layers = remember(viewport, masks, style, motionController, motionMembership, density) {
        buildList {
            val exits = motionController.activeExits
            var nextExit = 0
            for (slot in 0..masks.size) {
                while (nextExit < exits.size && (exits[nextExit].zSlot <= slot || slot == masks.size)) {
                    val exit = exits[nextExit++]
                    add(EraserWipeMask(exit, viewport.toCanvas(exit.rect), density.density))
                }
                val mask = masks.getOrNull(slot) ?: break
                val bounds = viewport.toCanvas(mask.value)
                val entry = motionController.activeEnterFor(mask.index)
                add(if (entry == null) ReviewMask(mask.value, bounds, style, mask.index) else PenDrawMask(entry, bounds, style))
            }
        }
    }
    val filteredMasks = rememberFilteredMasks(bitmap, layers)
    val liveMask = drag?.let { (start, end) ->
        remember(viewport, start, end, style) {
            RedactionGeometry.maskFromDrag(viewport, start, end, minimumMask)?.let {
                ReviewMask(it, viewport.toCanvas(it), style, null)
            }
        }
    }
    val livePreview = remember(bitmap, liveMask) {
        liveMask?.takeIf { it.style.usesSourcePixels }?.let {
            it.style.createMaskBitmap(bitmap, it.region.toBitmapRect(), LivePreviewLongSide)
        }
    }
    DisposableEffect(livePreview) { onDispose { livePreview?.recycle() } }
    val normalOutline = remember(density) {
        with(density) { listOf(Color.Black.copy(alpha = 0.55f) to 1.dp.toPx(), Color.White.copy(alpha = 0.85f) to 1.dp.toPx()) }
    }
    val selectedOutline = remember(density) {
        with(density) {
            listOf(Color.Black.copy(alpha = 0.75f) to 1.dp.toPx(), MaskHighlight to 2.dp.toPx(),
                Color.White.copy(alpha = 0.90f) to 0.75.dp.toPx())
        }
    }
    val destination = remember { RectF() }
    val imageDescription = stringResource(R.string.redaction_review_image_description, bitmap.width, bitmap.height)
    val selectLabel = stringResource(R.string.redaction_review_select)
    val removeLabel = stringResource(R.string.main_remove)

    Box(modifier.clipToBounds().onSizeChanged { canvasSize = it }) {
        Canvas(
            Modifier
                .fillMaxSize()
                .then(gestures)
                .semantics { contentDescription = imageDescription }
                .testTag("redaction-canvas"),
        ) {
            motionTick.longValue
            if (!viewport.isReady) return@Canvas
            val image = viewport.imageRect
            if (bitmap.hasAlpha()) drawRect(checker, image.topLeft, image.size)
            if (!bitmap.isRecycled) {
                destination.set(image.left, image.top, image.right, image.bottom)
                drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, null, destination, bitmapPaint) }
            }
            // Keeps bright images bounded against a light background.
            drawRect(Color.Black.copy(alpha = 0.28f), image.topLeft, image.size, style = Stroke(1.dp.toPx()))

            val native = drawContext.canvas.nativeCanvas
            for (i in layers.indices) {
                val layer = layers[i]
                val filtered = if (layer.style.usesSourcePixels) filteredMasks[layer.filterKey] else null
                when (layer) {
                    is PenDrawMask -> drawer.drawPenDrawMask(native, layer, bitmap, viewport, filtered)
                    is EraserWipeMask -> drawer.drawEraserWipeMask(native, layer, bitmap, viewport, filtered)
                    else -> drawer.drawStyledMask(native, layer, bitmap, viewport, filtered)
                }
            }

            // Keep selection legible above overlapping fills and unselected outlines.
            for (selectedPass in 0..1) {
                for (i in layers.indices) {
                    val layer = layers[i]
                    val selected = if (layer is EraserWipeMask) layer.exit.wasSelected else layer.index == selectedIndex
                    if (selected != (selectedPass == 1)) continue
                    val alpha = when (layer) {
                        is EraserWipeMask -> layer.phase.outlineAlpha
                        is PenDrawMask -> layer.phase.outlineAlpha
                        else -> 1f
                    }
                    drawer.drawNestedInnerOutline(native, layer.bounds, if (selected) selectedOutline else normalOutline, alpha)
                }
            }

            drag?.let { (start, end) ->
                if (liveMask != null) {
                    drawer.drawStyledMask(native, liveMask, bitmap, viewport, livePreview)
                    val rect = liveMask.bounds
                    drawer.drawNestedInnerOutline(native, rect, selectedOutline)
                    val tip = Offset(end.x.coerceIn(rect.left, rect.right), end.y.coerceIn(rect.top, rect.bottom))
                    val glyphScale = RedactionStrokeGeometry.computeGlyphScale(rect, density.density)
                    drawer.drawLiveDragNib(native, tip, glyphScale, style, density.density)
                } else {
                    val rect = Rect(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y))
                    clipRect(image.left, image.top, image.right, image.bottom) {
                        drawRect(Color.Black.copy(alpha = 0.55f), rect.topLeft, rect.size, style = Stroke(3.dp.toPx()))
                        drawRect(MaskHighlight, rect.topLeft, rect.size, style = Stroke(1.dp.toPx()))
                    }
                }
            }

            for (i in layers.indices) {
                val layer = layers[i]
                if (layer is EraserWipeMask) drawer.drawEraserCrumbs(native, layer, density.density)
            }
            for (i in layers.indices) {
                when (val layer = layers[i]) {
                    is PenDrawMask -> drawer.drawPenNibOverlay(native, layer, density.density)
                    is EraserWipeMask -> drawer.drawEraserOverlay(native, layer, density.density)
                }
            }
        }

        // The canvas owns touch input; these give each mask a TalkBack target and a remove action.
        if (viewport.isReady) {
            masks.forEachIndexed { position, mask ->
                val rect = viewport.toCanvas(mask.value)
                val isSelected = mask.index == selectedIndex
                val label = stringResource(R.string.redaction_review_area_position, position + 1, masks.size)
                Box(
                    Modifier
                        .offset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                        .size(with(density) { DpSize(rect.width.toDp(), rect.height.toDp()) })
                        .semantics {
                            contentDescription = label
                            role = Role.Button
                            selected = isSelected
                            onClick(selectLabel) {
                                onSelect(mask.index.takeUnless { isSelected })
                                true
                            }
                            customActions = listOf(
                                CustomAccessibilityAction(removeLabel) {
                                    onRemove(mask.index)
                                    true
                                },
                            )
                        }
                        .testTag("redaction-mask-${mask.index}"),
                )
            }
        }

        if (zoom > 1f) {
            Surface(
                onClick = {
                    zoom = 1f
                    pan = Offset.Zero
                },
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .semantics { role = Role.Button }
                    .testTag("redaction-zoom-reset"),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            ) {
                Text(
                    stringResource(R.string.redaction_review_reset_zoom),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

private fun IntRect.toBitmapRect() = BitmapRect(left, top, right, bottom)

@Composable
private fun rememberFilteredMasks(
    bitmap: Bitmap,
    layers: List<ReviewMask>,
): Map<Pair<String, IntRect>, Bitmap> {
    val cache = remember(bitmap) { mutableStateMapOf<Pair<String, IntRect>, Bitmap>() }
    val required = remember(layers) { layers.filter { it.style.usesSourcePixels }.distinctBy { it.filterKey } }
    for (layer in required) key(layer.filterKey) {
        val region = layer.region
        val style = layer.style
        val cacheKey = layer.filterKey
        val large = region.width.toLong() * region.height > SynchronousMaskPixels
        // Each distinct rectangle owns its entry across selection, zoom, and unrelated edits.
        DisposableEffect(bitmap, style.id) {
            val limit = if (large) LivePreviewLongSide else null
            style.createMaskBitmap(bitmap, region.toBitmapRect(), limit)?.let { cache[cacheKey] = it }
            onDispose { cache.remove(cacheKey)?.recycle() }
        }
        if (large) LaunchedEffect(bitmap, style.id) {
            var full: Bitmap? = null
            try {
                withContext(maskDispatcher) { full = style.createMaskBitmap(bitmap, region.toBitmapRect()) }
                full?.let {
                    cache.put(cacheKey, it)?.recycle()
                    full = null
                }
            } finally {
                // Cancellation can arrive between finishing the filter and returning to the UI.
                full?.recycle()
            }
        }
    }
    return cache
}

@Composable
private fun rememberRedactionChecker(): Shader {
    val tile = with(LocalDensity.current) { 8.dp.roundToPx() }.coerceAtLeast(1)
    return remember(tile) {
        val bitmap = ImageBitmap(tile * 2, tile * 2)
        val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
        val light = Paint().apply { color = Color(0xFFFFFFFF) }
        val dark = Paint().apply { color = Color(0xFFCCCCCC) }
        canvas.drawRect(0f, 0f, tile * 2f, tile * 2f, light)
        canvas.drawRect(0f, 0f, tile.toFloat(), tile.toFloat(), dark)
        canvas.drawRect(tile.toFloat(), tile.toFloat(), tile * 2f, tile * 2f, dark)
        ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated)
    }
}
