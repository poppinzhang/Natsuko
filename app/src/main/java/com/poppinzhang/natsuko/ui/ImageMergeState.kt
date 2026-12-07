package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.net.Uri
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.MergeDirection
import com.poppinzhang.natsuko.model.MergeOptions
import com.poppinzhang.natsuko.processing.ImagePreview
import com.poppinzhang.natsuko.processing.ImageSize

enum class MergeAnimationPhase { MERGING, MERGED, FINISHED }

data class MergeAnimationState(val runId: Long, val phase: MergeAnimationPhase = MergeAnimationPhase.MERGING)

/** The previewable images in output order, as the merge animation and result placeholder draw them. */
internal class MergeStage(
    val bitmaps: List<Bitmap>,
    val sizes: List<ImageSize>,
    val direction: MergeDirection,
    val spacingPx: Int,
    val fillColor: Int,
)

/** Null while a preview is still loading or when none could be decoded: there is nothing to animate. */
internal fun mergeStage(inputs: List<InputItem>, previews: Map<Uri, ImagePreview?>, options: MergeOptions): MergeStage? {
    if (inputs.any { it.uri !in previews }) return null
    val loaded = inputs.mapNotNull { previews[it.uri] }
    if (loaded.isEmpty()) return null
    return MergeStage(loaded.map { it.bitmap }, loaded.map { it.mergeSize }, options.direction, options.spacingPx, options.fillColor)
}
