package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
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
import kotlin.math.roundToInt

/** Space kept around the fitted image so its edges stay reachable by a drag. */
internal val RedactionCanvasMargin = 16.dp

// Outlines sit on the black fill in both themes, so they use fixed light colors.
private val MaskOutline = Color.White.copy(alpha = 0.7f)
private val MaskHighlight = Color(0xFFE0C47B)

private class RedactionCanvasInputs(
    val masks: List<IndexedValue<IntRect>>,
    val selectedIndex: Int?,
    val onSelect: (Int?) -> Unit,
    val onDraw: (IntRect) -> Unit,
)

/**
 * Shows the whole image with each mask as the opaque black the export paints. One finger drags
 * out a new mask and taps select; two fingers zoom and move the view, so inspecting details never
 * draws. Outlines are review-only and stay inside the masks, leaving every other pixel as saved.
 */
@Composable
internal fun RedactionCanvas(
    bitmap: Bitmap,
    masks: List<IndexedValue<IntRect>>,
    selectedIndex: Int?,
    onSelect: (Int?) -> Unit,
    onDraw: (IntRect) -> Unit,
    onRemove: (Int) -> Unit,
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
                    drawing -> RedactionGeometry.maskFromDrag(view, down.position, position, minimumMask)?.let(current.onDraw)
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

    val viewport = currentViewport()
    val checker = rememberRedactionCheckerBrush()
    val bitmapPaint = remember { android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG) }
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
            if (!viewport.isReady) return@Canvas
            val image = viewport.imageRect
            if (bitmap.hasAlpha()) drawRect(checker, image.topLeft, image.size)
            if (!bitmap.isRecycled) {
                destination.set(image.left, image.top, image.right, image.bottom)
                drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, null, destination, bitmapPaint) }
            }
            // Keeps bright images bounded against a light background.
            drawRect(Color.Black.copy(alpha = 0.28f), image.topLeft, image.size, style = Stroke(1.dp.toPx()))

            val rects = masks.map { it.index to viewport.toCanvas(it.value) }
            rects.forEach { (_, rect) -> drawRect(Color.Black, rect.topLeft, rect.size) }
            rects.forEach { (index, rect) -> if (index != selectedIndex) drawMaskOutline(rect, MaskOutline, 1.dp.toPx()) }
            rects.firstOrNull { it.first == selectedIndex }?.let { drawMaskOutline(it.second, MaskHighlight, 2.5.dp.toPx()) }

            drag?.let { (start, end) ->
                val pending = RedactionGeometry.maskFromDrag(viewport, start, end, minimumMask)
                if (pending != null) {
                    val rect = viewport.toCanvas(pending)
                    drawRect(Color.Black, rect.topLeft, rect.size)
                    drawMaskOutline(rect, MaskHighlight, 2.5.dp.toPx())
                } else {
                    // Too small to become a mask yet: show the drag without painting it black.
                    val rect = Rect(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y))
                        .intersect(image)
                    if (rect.width >= 0f && rect.height >= 0f) {
                        drawRect(MaskHighlight, rect.topLeft, rect.size, style = Stroke(1.dp.toPx()))
                    }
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

/** Drawn inside the mask so every pixel outside it looks exactly as it will be saved. */
private fun DrawScope.drawMaskOutline(rect: Rect, color: Color, width: Float) {
    val stroke = minOf(width, rect.width / 4f, rect.height / 4f)
    if (stroke <= 0f) return
    drawRect(
        color = color,
        topLeft = Offset(rect.left + stroke / 2f, rect.top + stroke / 2f),
        size = Size(rect.width - stroke, rect.height - stroke),
        style = Stroke(stroke),
    )
}

@Composable
private fun rememberRedactionCheckerBrush(): ShaderBrush {
    val tile = with(LocalDensity.current) { 8.dp.roundToPx() }.coerceAtLeast(1)
    return remember(tile) {
        val bitmap = ImageBitmap(tile * 2, tile * 2)
        val canvas = androidx.compose.ui.graphics.Canvas(bitmap)
        val light = Paint().apply { color = Color(0xFFFFFFFF) }
        val dark = Paint().apply { color = Color(0xFFCCCCCC) }
        canvas.drawRect(0f, 0f, tile * 2f, tile * 2f, light)
        canvas.drawRect(0f, 0f, tile.toFloat(), tile.toFloat(), dark)
        canvas.drawRect(tile.toFloat(), tile.toFloat(), tile * 2f, tile * 2f, dark)
        ShaderBrush(ImageShader(bitmap, TileMode.Repeated, TileMode.Repeated))
    }
}
