package com.poppinzhang.natsuko.model

enum class WatermarkType { VISIBLE, INVISIBLE }

enum class WatermarkPlacement { TILED, CENTER, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT }

/** Multiplies the tiled watermark's row and column steps. */
enum class VisibleWatermarkSpacing(val factor: Float) {
    COMPACT(0.75f),
    NORMAL(1.0f),
    SPARSE(1.35f),
}

/** Minimum luminance projection, in 8-bit levels, that each embedded block must reach. */
enum class InvisibleWatermarkStrength(val margin: Float) {
    LOW(16f),
    MEDIUM(24f),
    HIGH(36f),
}

data class VisibleWatermarkOptions(
    val placement: WatermarkPlacement = WatermarkPlacement.TILED,
    /** ARGB color; only its RGB channels are used. Opacity comes from [opacityPercent]. */
    val color: Int = 0xFFFFFFFF.toInt(),
    val opacityPercent: Int = 35,
    /** Text size as a percentage of the image's shorter edge. */
    val sizePercent: Int = 5,
    val rotationDegrees: Int = WatermarkOptions.DEFAULT_TILED_ROTATION,
    val spacing: VisibleWatermarkSpacing = VisibleWatermarkSpacing.NORMAL,
)

data class InvisibleWatermarkOptions(
    val strength: InvisibleWatermarkStrength = InvisibleWatermarkStrength.MEDIUM,
)

data class WatermarkOptions(
    val type: WatermarkType = WatermarkType.VISIBLE,
    val text: String = "",
    val visible: VisibleWatermarkOptions = VisibleWatermarkOptions(),
    val invisible: InvisibleWatermarkOptions = InvisibleWatermarkOptions(),
) {
    val trimmedText: String get() = text.trim()

    fun invisibleByteCount(): Int = trimmedText.toByteArray(Charsets.UTF_8).size

    fun isValid(): Boolean = when (type) {
        WatermarkType.VISIBLE -> trimmedText.isNotEmpty() && trimmedText.length <= MAX_VISIBLE_TEXT_LENGTH
        WatermarkType.INVISIBLE -> invisibleByteCount() in 1..MAX_INVISIBLE_TEXT_BYTES
    }

    companion object {
        const val MIN_OPACITY = 10
        const val MAX_OPACITY = 100
        const val MIN_SIZE_PERCENT = 2
        const val MAX_SIZE_PERCENT = 15
        const val MIN_ROTATION = -90
        const val MAX_ROTATION = 90
        const val MAX_VISIBLE_TEXT_LENGTH = 100
        const val MAX_INVISIBLE_TEXT_BYTES = 64
        const val DEFAULT_TILED_ROTATION = -30
        const val DEFAULT_SINGLE_ROTATION = 0
    }
}

data class InvisibleWatermarkExtractionResult(
    val found: Boolean,
    val text: String? = null,
)
