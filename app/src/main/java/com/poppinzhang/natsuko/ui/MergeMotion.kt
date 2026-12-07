package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Rect
import com.poppinzhang.natsuko.model.MergeDirection
import com.poppinzhang.natsuko.model.MergeGridLayout
import com.poppinzhang.natsuko.processing.ImageSize
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal object MergeMotion {
    const val TRANSITION_MS = 200
    /** The pieces rest for a moment as the preview showed them, then part while the page settles. */
    const val OPEN_MS = 400
    const val OPEN_HOLD_MS = 60
    const val TRACE_MS = 620
    const val SHIMMER_MS = 1250
    const val SNAP_MS = 260
    const val SNAP_HIT_MS = 120
    const val SNAP_REBOUND_MS = 75
    const val REBOUND = 0.12f
    private const val STAGGERED_STROKE_FRACTION = 0.75f
    private const val FLASH_MS = 110f
    private const val COMET_ALPHA = 0.6f
    private const val COMET_FADE = 0.15f

    /** How far the pieces have left the previewed layout: 0 as previewed, 1 fully apart. */
    fun opening(progress: Float): Float {
        val moving = ((progress * OPEN_MS - OPEN_HOLD_MS) / (OPEN_MS - OPEN_HOLD_MS)).coerceIn(0f, 1f)
        val remaining = 1f - moving
        return 1f - remaining * remaining * remaining
    }

    /**
     * The gap left between the pieces: 1 fully apart, 0 touching. Speed builds until contact, so
     * the pieces stop dead and bounce once instead of easing in.
     */
    fun closing(progress: Float): Float {
        val millis = progress.coerceIn(0f, 1f) * SNAP_MS
        if (millis < SNAP_HIT_MS) {
            val approach = millis / SNAP_HIT_MS
            return 1f - approach * approach
        }
        val bounce = (millis - SNAP_HIT_MS) / SNAP_REBOUND_MS
        return if (bounce >= 1f) 0f else REBOUND * 4f * bounce * (1f - bounce)
    }

    /** Outlines start one after another and all close their first lap together. */
    fun traceProgress(progress: Float, index: Int, count: Int): Float {
        if (progress >= 1f || count <= 1) return progress.coerceIn(0f, 1f)
        val start = (1f - STAGGERED_STROKE_FRACTION) * index / (count - 1)
        return ((progress - start) / STAGGERED_STROKE_FRACTION).coerceIn(0f, 1f)
    }

    /** The outlines ride the pieces into the collision and are gone once it has settled. */
    fun traceAlpha(snap: Float): Float {
        val millis = snap.coerceIn(0f, 1f) * SNAP_MS
        return if (millis <= SNAP_HIT_MS) 1f else 1f - (millis - SNAP_HIT_MS) / (SNAP_MS - SNAP_HIT_MS)
    }

    fun impactFlash(snap: Float): Float {
        val since = snap.coerceIn(0f, 1f) * SNAP_MS - SNAP_HIT_MS
        return if (since <= 0f || since >= FLASH_MS) 0f else sin(since / FLASH_MS * PI).toFloat()
    }

    /** Position of the spark that keeps circling a finished outline, counted from [start]. */
    fun lap(shimmer: Float, start: Float): Float = (shimmer - start).mod(1f)

    fun cometAlpha(lap: Float): Float = COMET_ALPHA * ((1f - lap) / COMET_FADE).coerceIn(0f, 1f)
}

/**
 * One cell of the merged canvas: an image with the fill colour around it, or an empty grid cell.
 * It starts where the configuration preview showed it, steps back and apart from its neighbours,
 * and slides straight into them again without changing size.
 */
internal data class MergeStagePiece(
    val previewed: Rect,
    val separated: Rect,
    val merged: Rect,
    /** The image inside [previewed]; null for an empty grid cell. */
    val image: Rect?,
) {
    /** [image] as it sits in [cell], one of this piece's rectangles or a blend of two of them. */
    fun imageIn(cell: Rect): Rect? = image?.let {
        val scaleX = cell.width / previewed.width
        val scaleY = cell.height / previewed.height
        Rect(
            cell.left + (it.left - previewed.left) * scaleX, cell.top + (it.top - previewed.top) * scaleY,
            cell.left + (it.right - previewed.left) * scaleX, cell.top + (it.bottom - previewed.top) * scaleY,
        )
    }
}

/**
 * [previewed] and [merged] are the whole canvas before the pieces part and after they have met.
 * [pieces] holds one entry per image in output order, followed by any empty grid cells.
 */
internal data class MergeStageLayout(val previewed: Rect, val merged: Rect, val pieces: List<MergeStagePiece>)

/**
 * Cuts the merged canvas along the seams between images. Previewed, the cells reproduce the
 * configuration preview fitted into the same bounds. Separated, they are reduced until a visible
 * gap fits between them with [margin] to spare for their outlines. Merged, they have closed that
 * gap around the middle of the stage.
 */
internal fun mergeStageLayout(
    sizes: List<ImageSize>,
    direction: MergeDirection,
    spacingPx: Int,
    width: Float,
    height: Float,
    margin: Float,
    gutter: Float,
): MergeStageLayout {
    val plan = mergePreviewLayout(
        sizes, direction, floor(width).toInt().coerceAtLeast(1), floor(height).toInt().coerceAtLeast(1), spacingPx,
    )
    val left = ((width - plan.width) / 2f).roundToInt().toFloat()
    val top = ((height - plan.height) / 2f).roundToInt().toFloat()
    val columns = when (direction) {
        MergeDirection.HORIZONTAL -> sizes.size
        MergeDirection.VERTICAL -> 1
        MergeDirection.GRID -> MergeGridLayout.columnCount(sizes.size)
    }
    val rows = (sizes.size + columns - 1) / columns
    // A seam runs through the middle of the spacing. Grid cells are equal, so the middle between
    // two neighbouring image centres is the middle of the spacing as well.
    val grid = direction == MergeDirection.GRID
    val xs = seams(columns, plan.width) { column ->
        val image = plan.placements[column]
        if (grid) (image.left + image.width / 2f).let { it to it } else image.left.toFloat() to (image.left + image.width).toFloat()
    }
    val ys = seams(rows, plan.height) { row ->
        val image = plan.placements[row * columns]
        if (grid) (image.top + image.height / 2f).let { it to it } else image.top.toFloat() to (image.top + image.height).toFloat()
    }

    val gap = listOfNotNull(
        if (columns > 1) plan.width * MAX_GAP_SHARE / (columns - 1) else null,
        if (rows > 1) plan.height * MAX_GAP_SHARE / (rows - 1) else null,
        gutter,
    ).min().coerceAtLeast(0f)
    val gapsWidth = (columns - 1) * gap
    val gapsHeight = (rows - 1) * gap
    val scale = min(
        ((width - 2 * margin).coerceAtLeast(1f) - gapsWidth) / plan.width,
        ((height - 2 * margin).coerceAtLeast(1f) - gapsHeight) / plan.height,
    ).coerceIn(MIN_SEPARATED_SCALE, 1f)
    val mergedLeft = (width - plan.width * scale) / 2f
    val mergedTop = (height - plan.height * scale) / 2f

    return MergeStageLayout(
        previewed = Rect(left, top, left + plan.width, top + plan.height),
        merged = Rect(mergedLeft, mergedTop, mergedLeft + plan.width * scale, mergedTop + plan.height * scale),
        pieces = List(columns * rows) { index ->
            val column = index % columns
            val row = index / columns
            val merged = Rect(
                mergedLeft + xs[column] * scale, mergedTop + ys[row] * scale,
                mergedLeft + xs[column + 1] * scale, mergedTop + ys[row + 1] * scale,
            )
            MergeStagePiece(
                previewed = Rect(left + xs[column], top + ys[row], left + xs[column + 1], top + ys[row + 1]),
                // Every gap opens around the centre, so the pieces close in on the middle together.
                separated = merged.translate((column - (columns - 1) / 2f) * gap, (row - (rows - 1) / 2f) * gap),
                merged = merged,
                image = plan.placements.getOrNull(index)?.let {
                    Rect(left + it.left, top + it.top, left + it.left + it.width, top + it.top + it.height)
                },
            )
        },
    )
}

private const val MAX_GAP_SHARE = 0.3f
private const val MIN_SEPARATED_SCALE = 0.05f

private fun seams(tracks: Int, extent: Int, track: (Int) -> Pair<Float, Float>): FloatArray =
    FloatArray(tracks + 1) { index ->
        when (index) {
            0 -> 0f
            tracks -> extent.toFloat()
            else -> (track(index - 1).second + track(index).first) / 2f
        }
    }
