package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Rect
import com.poppinzhang.natsuko.model.SplitDirection
import com.poppinzhang.natsuko.processing.SplitPlan
import kotlin.math.min

internal object SplitMotion {
    const val TRANSITION_MS = 200
    const val TRACE_MS = 620
    const val SHIMMER_MS = 1250
    const val SNAP_MS = 140
    const val SNAP_PEAK_MS = 55
    const val OVERSHOOT = 1.13f
    private const val STAGGERED_STROKE_FRACTION = 0.34f

    fun lineProgress(progress: Float, index: Int, plan: SplitPlan): Float {
        if (progress >= 1f || plan.direction == SplitDirection.HORIZONTAL || plan.dividers.size == 1) return progress
        // Overlap neighboring strokes so even 19 guides have time to visibly draw.
        val start = (1f - STAGGERED_STROKE_FRACTION) * index / plan.dividers.lastIndex
        return ((progress - start) / STAGGERED_STROKE_FRACTION).coerceIn(0f, 1f)
    }

    fun separation(progress: Float): Float {
        val millis = progress * SNAP_MS
        return if (millis < SNAP_PEAK_MS) {
            val remaining = 1f - millis / SNAP_PEAK_MS
            OVERSHOOT * (1f - remaining * remaining)
        } else {
            val remaining = (SNAP_MS - millis) / (SNAP_MS - SNAP_PEAK_MS)
            1f + (OVERSHOOT - 1f) * remaining * remaining
        }
    }
}

internal data class SplitPieceBounds(val joined: Rect, val separated: Rect)

internal data class SplitStageLayout(val image: Rect, val pieces: List<SplitPieceBounds>)

/** Fit the oriented source and reserve a visible gutter for each cut, including on tiny originals. */
internal fun splitStageLayout(plan: SplitPlan, width: Float, height: Float, margin: Float, gutter: Float): SplitStageLayout {
    val innerW = (width - 2 * margin).coerceAtLeast(1f)
    val innerH = (height - 2 * margin).coerceAtLeast(1f)
    val fullFit = min(innerW / plan.sourceWidth, innerH / plan.sourceHeight)
    val horizontal = plan.direction == SplitDirection.HORIZONTAL
    val cuts = plan.dividers.size
    val gap = min(gutter, plan.axisLength * fullFit * 0.25f / cuts)
    val gapsW = if (horizontal) cuts * gap else 0f
    val gapsH = if (horizontal) 0f else cuts * gap
    val fit = min((innerW - gapsW) / plan.sourceWidth, (innerH - gapsH) / plan.sourceHeight)
    val left = (width - plan.sourceWidth * fit) / 2
    val top = (height - plan.sourceHeight * fit) / 2
    return SplitStageLayout(
        Rect(left, top, left + plan.sourceWidth * fit, top + plan.sourceHeight * fit),
        plan.slices.map { slice ->
            val joined = Rect(
                left + slice.left * fit, top + slice.top * fit,
                left + slice.right * fit, top + slice.bottom * fit,
            )
            val shift = (slice.index - cuts / 2f) * gap
            val separated = if (horizontal) joined.translate(shift, 0f) else joined.translate(0f, shift)
            SplitPieceBounds(joined, separated)
        },
    )
}
