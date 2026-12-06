package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import androidx.annotation.StringRes
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.RedactionCategory
import com.poppinzhang.natsuko.processing.RedactionPatternMath.MarkerBandBuffer
import com.poppinzhang.natsuko.processing.RedactionPatternMath.MarkerCubic
import com.poppinzhang.natsuko.processing.RedactionPatternMath.MarkerLayoutMode
import com.poppinzhang.natsuko.processing.RedactionPatternMath.MarkerStrokeBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

interface RedactionStyleRenderer {
    /** Stable identifier for review state, lookup, and the `redaction-style-<id>` test tag. */
    val id: String
    val category: RedactionCategory
    @get:StringRes val labelRes: Int
    @get:StringRes val accessibilityLabelRes: Int get() = labelRes
    val usesSourcePixels: Boolean get() = false

    /** Paint exclusively inside [targetRect]. [sourceRect] refers to the original image. */
    fun renderMask(canvas: Canvas, targetRect: RectF, source: Bitmap, sourceRect: Rect)

    /** Caller owns the returned ROI bitmap. A null [maxLongSide] requests export quality. */
    fun createMaskBitmap(source: Bitmap, sourceRect: Rect, maxLongSide: Int? = null): Bitmap? = null

    fun renderSwatch(canvas: Canvas, width: Float, height: Float)
}

object RedactionStyleRegistry {
    val solidStyles = listOf(
        SolidRedactionStyle("solid_black", R.string.redaction_review_style_solid_black, 0xFF000000.toInt()),
        SolidRedactionStyle("solid_white", R.string.redaction_review_style_solid_white, 0xFFFFFFFF.toInt()),
        SolidRedactionStyle("solid_red", R.string.redaction_review_style_solid_red, 0xFFE53935.toInt()),
        SolidRedactionStyle("solid_blue", R.string.redaction_review_style_solid_blue, 0xFF1E88E5.toInt()),
        SolidRedactionStyle("solid_yellow", R.string.redaction_review_style_solid_yellow, 0xFFFDD835.toInt()),
    )
    private val mediumBlur = PixelRedactionStyle(
        "blur_medium", R.string.redaction_review_style_blur_medium, BlurPreset.MEDIUM,
        R.string.redaction_review_style_blur_medium_description,
    )
    val blurStyles: List<RedactionStyleRenderer> = listOf(
        PixelRedactionStyle("blur_light", R.string.redaction_review_style_blur_light, BlurPreset.LIGHT,
            R.string.redaction_review_style_blur_light_description),
        mediumBlur,
        PixelRedactionStyle("blur_heavy", R.string.redaction_review_style_blur_heavy, BlurPreset.HEAVY,
            R.string.redaction_review_style_blur_heavy_description),
        PixelRedactionStyle("blur_mosaic", R.string.redaction_review_style_blur_mosaic, BlurPreset.MOSAIC),
    )

    /** Single registration point for new creative effects. The picker discovers them in list order. */
    val cuteStyles: List<RedactionStyleRenderer> = listOf(
        PolkaDotRedactionStyle("cute_blue_dots", R.string.redaction_review_style_cute_blue_dots, 0xFF9FDED6.toInt()),
        PolkaDotRedactionStyle("cute_pink_dots", R.string.redaction_review_style_cute_pink_dots, 0xFFF6B8C8.toInt()),
        TiledHeartsRedactionStyle("cute_cream_hearts", R.string.redaction_review_style_cute_cream_hearts,
            0xFFFFF6E8.toInt(), 0xFFE85D68.toInt()),
        BandAidRedactionStyle("cute_cream_bandaid", R.string.redaction_review_style_cute_cream_bandaid),
        MarkerScribbleRedactionStyle("cute_marker_scribble", R.string.redaction_review_style_cute_marker_scribble),
        PencilScribbleRedactionStyle("cute_pencil_scribble", R.string.redaction_review_style_cute_pencil_scribble),
    )
    val defaultStyle: RedactionStyleRenderer = solidStyles.first()
    val all: List<RedactionStyleRenderer> = solidStyles + blurStyles + cuteStyles

    fun presetsFor(category: RedactionCategory): List<RedactionStyleRenderer> = when (category) {
        RedactionCategory.SOLID -> solidStyles
        RedactionCategory.BLUR -> blurStyles
        RedactionCategory.CUTE -> cuteStyles
    }

    fun defaultFor(category: RedactionCategory): RedactionStyleRenderer = when (category) {
        RedactionCategory.SOLID -> defaultStyle
        RedactionCategory.BLUR -> mediumBlur
        RedactionCategory.CUTE -> cuteStyles.first()
    }

    fun findById(id: String): RedactionStyleRenderer? = all.firstOrNull { it.id == id }
}

private inline fun Canvas.clipped(rect: RectF, draw: () -> Unit) = clipped(rect.left, rect.top, rect.right, rect.bottom, draw)

private inline fun Canvas.clipped(left: Float, top: Float, right: Float, bottom: Float, draw: () -> Unit) {
    val saved = save()
    try {
        if (clipRect(left, top, right, bottom)) draw()
    } finally {
        restoreToCount(saved)
    }
}

private fun fillPaint(argb: Int, antialias: Boolean = false) = Paint().apply {
    color = argb
    style = Paint.Style.FILL
    isAntiAlias = antialias
}

class SolidRedactionStyle(
    override val id: String,
    @get:StringRes override val labelRes: Int,
    val argb: Int,
) : RedactionStyleRenderer {
    init { require(argb ushr 24 == 255) }
    override val category = RedactionCategory.SOLID
    private val ink by lazy { fillPaint(argb) }

    override fun renderMask(canvas: Canvas, targetRect: RectF, source: Bitmap, sourceRect: Rect) {
        canvas.clipped(targetRect) { canvas.drawRect(targetRect, ink) }
    }

    override fun renderSwatch(canvas: Canvas, width: Float, height: Float) {
        canvas.drawRect(0f, 0f, width, height, ink)
    }
}

internal enum class BlurPreset(
    private val fraction: Float,
    private val minimum: Int,
    private val maximum: Int,
    val swatchStrength: Int,
) {
    LIGHT(0.06f, 3, 36, 2),
    MEDIUM(0.12f, 7, 72, 4),
    HEAVY(0.22f, 14, 128, 8),
    MOSAIC(0.15f, 10, 48, 8);

    fun strength(width: Int, height: Int): Int {
        val shortSide = minOf(width, height)
        val strength = (fraction * shortSide).roundToInt().coerceIn(minimum, maximum)
        return if (this == MOSAIC) minOf(strength, shortSide.coerceAtLeast(1)) else strength
    }

    fun workingScale(width: Int, height: Int, strength: Int, maxLongSide: Int?): Float {
        val shortSide = minOf(width, height)
        val downsample = if (this != MOSAIC && strength > 12) (strength / 8).coerceIn(1, 8) else 1
        val scale = maxOf(1f / downsample, minOf(shortSide, 4).toFloat() / shortSide)
        if (maxLongSide == null) return scale
        require(maxLongSide > 0)
        return minOf(scale, maxLongSide.toFloat() / maxOf(width, height))
    }
}

/** CPU filters operate in-place on an isolated ROI, in unpremultiplied Android getPixels format. */
internal object RedactionBlurMath {
    /** Accumulate premultiplied channels at full precision. Divide by the unrounded alpha sum. */
    private class PixelSum(private val hasAlpha: Boolean) {
        private var weight = 0L
        private var red = 0L
        private var green = 0L
        private var blue = 0L

        fun add(pixel: Int, multiplicity: Int = 1) {
            val delta = multiplicity.toLong() * if (hasAlpha) pixel ushr 24 else 1
            weight += delta
            red += (pixel ushr 16 and 255) * delta
            green += (pixel ushr 8 and 255) * delta
            blue += (pixel and 255) * delta
        }

        fun average(count: Int): Int {
            val alpha = if (hasAlpha) ((weight + count / 2) / count).toInt() else 255
            if (alpha == 0) return 0
            val half = weight / 2
            val r = ((red + half) / weight).toInt()
            val g = ((green + half) / weight).toInt()
            val b = ((blue + half) / weight).toInt()
            return (alpha shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    fun boxBlur3Pass(pixels: IntArray, width: Int, height: Int, radius: Int, hasAlpha: Boolean) {
        require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height)
        require(radius in 0..(Int.MAX_VALUE / 2))
        if (radius == 0) return
        val scratch = IntArray(pixels.size)
        repeat(3) {
            for (row in 0 until height) blurLine(pixels, scratch, row * width, 1, width, radius, hasAlpha)
            for (col in 0 until width) blurLine(scratch, pixels, col, width, height, radius, hasAlpha)
        }
    }

    private fun blurLine(
        source: IntArray, destination: IntArray, start: Int, stride: Int, length: Int, radius: Int, hasAlpha: Boolean,
    ) {
        val sum = PixelSum(hasAlpha)
        val last = length - 1
        // Initialize the clamped window in at most one line scan, even on a one-pixel strip.
        sum.add(source[start], radius + 1)
        for (i in 1..minOf(radius, last)) sum.add(source[start + i * stride])
        if (radius > last) sum.add(source[start + last * stride], radius - last)

        val count = radius * 2 + 1
        for (i in 0 until length) {
            destination[start + i * stride] = sum.average(count)
            val leaving = (i - radius).coerceAtLeast(0)
            val entering = i + minOf(radius + 1, last - i)
            sum.add(source[start + leaving * stride], -1)
            sum.add(source[start + entering * stride])
        }
    }

    fun mosaic(pixels: IntArray, width: Int, height: Int, blockSize: Int, hasAlpha: Boolean) {
        require(width > 0 && height > 0 && pixels.size.toLong() >= width.toLong() * height && blockSize > 0)
        for (top in 0 until height step blockSize) {
            val bottom = top + minOf(blockSize, height - top)
            for (left in 0 until width step blockSize) {
                val right = left + minOf(blockSize, width - left)
                val sum = PixelSum(hasAlpha)
                for (y in top until bottom) {
                    for (x in left until right) sum.add(pixels[y * width + x])
                }
                val color = sum.average((right - left) * (bottom - top))
                for (y in top until bottom) pixels.fill(color, y * width + left, y * width + right)
            }
        }
    }

    const val SWATCH_SIDE = 32

    fun swatchMotif(): IntArray = IntArray(SWATCH_SIDE * SWATCH_SIDE) { index ->
        val x = index % SWATCH_SIDE
        val y = index / SWATCH_SIDE
        when {
            abs(x - y) <= 2 -> 0xFFFFFFFF.toInt()
            x < 16 && y < 16 -> 0xFF7EC8E3.toInt()
            y < 16 -> 0xFFF6C85F.toInt()
            x < 16 -> 0xFFE87A90.toInt()
            else -> 0xFF3D405B.toInt()
        }
    }
}

private class PixelRedactionStyle(
    override val id: String,
    @get:StringRes override val labelRes: Int,
    private val preset: BlurPreset,
    @get:StringRes override val accessibilityLabelRes: Int = labelRes,
) : RedactionStyleRenderer {
    override val category = RedactionCategory.BLUR
    override val usesSourcePixels = true
    private val swatchPaint by lazy {
        Paint().apply {
            isFilterBitmap = preset != BlurPreset.MOSAIC
            isAntiAlias = false
        }
    }
    // Export replaces even translucent source pixels. Swatches composite onto the UI.
    private val ink by lazy { Paint(swatchPaint).apply { blendMode = BlendMode.SRC } }

    private val swatch by lazy {
        val side = RedactionBlurMath.SWATCH_SIDE
        val pixels = RedactionBlurMath.swatchMotif()
        filter(pixels, side, side, preset.swatchStrength, false)
        Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888)
    }

    override fun renderSwatch(canvas: Canvas, width: Float, height: Float) {
        canvas.drawBitmap(swatch, null, RectF(0f, 0f, width, height), swatchPaint)
    }

    override fun renderMask(canvas: Canvas, targetRect: RectF, source: Bitmap, sourceRect: Rect) {
        canvas.clipped(targetRect) {
            val mask = createMaskBitmap(source, sourceRect) ?: return@clipped
            try {
                canvas.drawBitmap(mask, null, targetRect, ink)
            } finally {
                mask.recycle()
            }
        }
    }

    override fun createMaskBitmap(source: Bitmap, sourceRect: Rect, maxLongSide: Int?): Bitmap? {
        val roi = Rect(sourceRect)
        if (!roi.intersect(0, 0, source.width, source.height) || roi.isEmpty) return null
        val strength = preset.strength(roi.width(), roi.height())
        val scale = preset.workingScale(roi.width(), roi.height(), strength, maxLongSide)
        val w = (roi.width() * scale).roundToInt().coerceAtLeast(1)
        val h = (roi.height() * scale).roundToInt().coerceAtLeast(1)
        if (w == roi.width() && h == roi.height()) {
            return filteredBitmap(source, roi.left, roi.top, w, h, strength)
        }
        // Sample directly into the working size. A live preview of a large drag needs only
        // the bounded thumbnail, and the source rectangle confines sampling to the mask.
        val scaled = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            scaled.setHasAlpha(source.hasAlpha())
            Canvas(scaled).drawBitmap(source, roi, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            return filteredBitmap(scaled, 0, 0, w, h, (strength * scale).roundToInt().coerceAtLeast(1))
        } finally {
            scaled.recycle()
        }
    }

    private fun filteredBitmap(source: Bitmap, left: Int, top: Int, w: Int, h: Int, strength: Int): Bitmap {
        // A full-resolution mosaic needs only one row of blocks in memory at a time.
        val rows = if (preset == BlurPreset.MOSAIC) minOf(h, strength) else h
        val pixels = IntArray(w * rows)
        val result = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var ready = false
        try {
            for (y in 0 until h step rows) {
                val count = minOf(rows, h - y)
                source.getPixels(pixels, 0, w, left, top + y, w, count)
                filter(pixels, w, count, strength, source.hasAlpha())
                result.setPixels(pixels, 0, w, 0, y, w, count)
            }
            ready = true
            return result
        } finally {
            if (!ready) result.recycle()
        }
    }

    private fun filter(pixels: IntArray, w: Int, h: Int, strength: Int, hasAlpha: Boolean) {
        if (preset == BlurPreset.MOSAIC) RedactionBlurMath.mosaic(pixels, w, h, strength, hasAlpha)
        else RedactionBlurMath.boxBlur3Pass(pixels, w, h, strength, hasAlpha)
    }
}

internal object RedactionPatternMath {
    const val MARKER_PAPER_BG = 0xFFF6F1E6.toInt()
    const val MARKER_INK_BLEED = 0x18353B4A
    const val MARKER_INK_BODY = 0xCE171922.toInt()
    const val MARKER_INK_FIBER_WET = 0x4A11131B
    const val MARKER_INK_FIBER_DRY = 0x3CEAE3D5
    const val MARKER_INK_POOL = 0x38101219

    const val MARKER_BAND_OVERLAP = 0.30f
    const val MARKER_MAX_STROKES_PER_BAND = 180
    const val MARKER_DETAIL_MIN_NIB = 2.2f

    enum class MarkerLayoutMode { SINGLE_HORIZONTAL, MULTI_HORIZONTAL, VERTICAL_COLUMN }

    data class MarkerStroke(
        val band: Int, val index: Int, val isUp: Boolean,
        val p0x: Float, val p0y: Float, val p1x: Float, val p1y: Float,
        val p2x: Float, val p2y: Float, val p3x: Float, val p3y: Float,
        val nx: Float, val ny: Float, val strokeWidth: Float, val alphaScale: Float,
        val dryAlphaScale: Float, val hasTurnaroundPool: Boolean,
    )

    data class MarkerBand(val bandIndex: Int, val nibWidth: Float, val strokes: List<MarkerStroke>)
    data class MarkerPlan(val mode: MarkerLayoutMode, val rotated90: Boolean, val bands: List<MarkerBand>)

    private const val CH_PEAK_Y = 1
    private const val CH_DX = 2
    private const val CH_BACKTRACK = 3
    private const val CH_TURN_OX = 4
    private const val CH_TURN_OY = 5
    private const val CH_BOW1 = 6
    private const val CH_BOW2 = 7
    private const val CH_WIDTH = 8
    private const val CH_ALPHA = 9
    private const val CH_WET_OFF = 10
    private const val CH_DRY_OFF = 11
    private const val CH_TURN_DWELL = 12
    private const val CH_RIBBON_STAGGER = 13

    internal fun markerHash01(band: Int, index: Int, channel: Int): Float {
        var h = (band * 0x9E3779B9.toInt()) xor (index * 0x85EBCA6B.toInt()) xor
            (channel * 0xC2B2AE35.toInt()) xor 0x27D4EB2D
        h = (h xor (h ushr 16)) * 0x7FEB352D
        h = (h xor (h ushr 15)) * 0x846CA68B.toInt()
        h = h xor (h ushr 16)
        return (h ushr 8) / 16777216f
    }

    internal fun markerHashSigned(band: Int, index: Int, channel: Int): Float =
        markerHash01(band, index, channel) * 2f - 1f

    open class MarkerCubic {
        var p0x = 0f
        var p0y = 0f
        var p1x = 0f
        var p1y = 0f
        var p2x = 0f
        var p2y = 0f
        var p3x = 0f
        var p3y = 0f

        /** Keep the right subdivision at t0, then the left subdivision at t1. Safe in place. */
        fun setSubCubic(source: MarkerCubic, t0: Float, t1: Float) {
            if (t0 >= 1f) {
                p0x = source.p3x; p1x = source.p3x; p2x = source.p3x; p3x = source.p3x
                p0y = source.p3y; p1y = source.p3y; p2y = source.p3y; p3y = source.p3y
                return
            }
            val u = (t1 - t0) / (1f - t0)
            subAxis(source.p0x, source.p1x, source.p2x, source.p3x, t0, u) { a, b, c, d ->
                p0x = a
                p1x = b
                p2x = c
                p3x = d
            }
            subAxis(source.p0y, source.p1y, source.p2y, source.p3y, t0, u) { a, b, c, d ->
                p0y = a
                p1y = b
                p2y = c
                p3y = d
            }
        }

        private inline fun subAxis(
            a: Float, b: Float, c: Float, d: Float, t0: Float, u: Float,
            write: (Float, Float, Float, Float) -> Unit,
        ) {
            val ab = a + (b - a) * t0
            val bc = b + (c - b) * t0
            val cd = c + (d - c) * t0
            val abc = ab + (bc - ab) * t0
            val bcd = bc + (cd - bc) * t0
            val start = abc + (bcd - abc) * t0
            val q1 = start + (bcd - start) * u
            val middle = bcd + (cd - bcd) * u
            val end = cd + (d - cd) * u
            val q2 = q1 + (middle - q1) * u
            val right = middle + (end - middle) * u
            write(start, q1, q2, q2 + (right - q2) * u)
        }
    }

    class MarkerStrokeBuffer : MarkerCubic() {
        var index = 0
        var isUp = false
        var nx = 0f
        var ny = 0f
        var strokeWidth = 0f
        var alphaScale = 0f
        var dryAlphaScale = 0f

        fun setWristArc(t1: Float, t2: Float, bow1: Float, bow2: Float): Boolean {
            val dx = p3x - p0x
            val dy = p3y - p0y
            val length = hypot(dx, dy)
            if (length < 1e-3f) return false
            nx = -dy / length
            ny = dx / length
            p1x = p0x + dx * t1 + nx * (length * bow1)
            p1y = p0y + dy * t1 + ny * (length * bow1)
            p2x = p0x + dx * t2 + nx * (length * bow2)
            p2y = p0y + dy * t2 + ny * (length * bow2)
            return true
        }

        fun stretchX(origin: Float, scale: Float) {
            p0x = origin + (p0x - origin) * scale
            p1x = origin + (p1x - origin) * scale
            p2x = origin + (p2x - origin) * scale
            p3x = origin + (p3x - origin) * scale
            val dx = p3x - p0x
            val dy = p3y - p0y
            val length = hypot(dx, dy)
            nx = -dy / length
            ny = dx / length
        }
    }

    /** A renderer reuses one band for every row and frame, including while the mask is resized. */
    class MarkerBandBuffer {
        val strokes = Array(MARKER_MAX_STROKES_PER_BAND) { MarkerStrokeBuffer() }
        var count = 0
        var nibWidth = 0f
    }

    fun markerPlan(width: Float, height: Float, swatch: Boolean = false): MarkerPlan {
        val mode = markerMode(width, height, swatch)
        val buffer = MarkerBandBuffer()
        val bands = buildList {
            forEachMarkerBand(width, height, swatch, mode, buffer) { b ->
                add(MarkerBand(b, buffer.nibWidth, List(buffer.count) { i ->
                    with(buffer.strokes[i]) {
                        MarkerStroke(b, index, isUp, p0x, p0y, p1x, p1y, p2x, p2y, p3x, p3y,
                            nx, ny, strokeWidth, alphaScale, dryAlphaScale, i < buffer.count - 1)
                    }
                }))
            }
        }
        return MarkerPlan(mode, mode == MarkerLayoutMode.VERTICAL_COLUMN, bands)
    }

    fun markerMode(width: Float, height: Float, swatch: Boolean): MarkerLayoutMode = when {
        swatch -> MarkerLayoutMode.SINGLE_HORIZONTAL
        width / height < 0.55f -> MarkerLayoutMode.VERTICAL_COLUMN
        width / height >= 1.45f || minOf(width, height) < 12f -> MarkerLayoutMode.SINGLE_HORIZONTAL
        else -> MarkerLayoutMode.MULTI_HORIZONTAL
    }

    inline fun forEachMarkerBand(
        width: Float, height: Float, swatch: Boolean, mode: MarkerLayoutMode, buffer: MarkerBandBuffer,
        draw: (bandIndex: Int) -> Unit,
    ) {
        if (swatch) {
            fillMarkerSwatch(width, height, buffer)
            draw(0)
            return
        }
        val rotated = mode == MarkerLayoutMode.VERTICAL_COLUMN
        val bandW = if (rotated) height else width
        val totalH = if (rotated) width else height
        val count = when {
            mode != MarkerLayoutMode.MULTI_HORIZONTAL -> 1
            width / height >= 0.85f -> 2
            else -> 3
        }
        val bandH = totalH / (count - (count - 1) * MARKER_BAND_OVERLAP)
        val pitchY = bandH * (1f - MARKER_BAND_OVERLAP)
        for (b in 0 until count) {
            fillMarkerBand(b, count, bandW, bandH, -totalH * 0.5f + bandH * 0.5f + b * pitchY, buffer)
            draw(b)
        }
    }

    private fun fillMarkerBand(b: Int, bandCount: Int, bandW: Float, bandH: Float, cy: Float, band: MarkerBandBuffer) {
        val rawNib = (0.255f * bandH).coerceAtLeast(if (bandH < 4f) 0.75f else 1f)
        val margin = minOf(rawNib * 0.56f, bandW * 0.15f)
        val span = (bandW - 2f * margin).coerceAtLeast(bandW * 0.70f)
        val startX = -bandW * 0.5f + margin
        val nominalHalfStep = 0.148f * bandH
        val cappedHalfStep = span / (MARKER_MAX_STROKES_PER_BAND - 8).toFloat()
        val step = maxOf(nominalHalfStep, cappedHalfStep).coerceAtMost(span / 3.5f)
        val stretch = (step / nominalHalfStep).coerceAtLeast(1f)
        val nib = rawNib * minOf(1.65f, 1f + 0.28f * (stretch - 1f))
        band.nibWidth = nib
        band.count = 0
        val startUp = (b and 1) == 0
        var cursor = when (b % 3) {
            1 -> 0.42f * step
            2 -> 0.22f * step
            else -> 0f
        }
        fun vertexY(index: Int, top: Boolean): Float {
            val outer = if (top) b == 0 else b == bandCount - 1
            val wave = 0.032f * bandH * sin(index * 0.73f + b * 2.1f)
            val jitter = 0.080f * bandH * markerHashSigned(b, index, CH_PEAK_Y)
            val rawAmp = if (outer) {
                (0.285f * bandH + wave + jitter).coerceIn(0.20f * bandH, 0.355f * bandH)
            } else {
                (0.365f * bandH + wave + jitter).coerceIn(0.28f * bandH, 0.45f * bandH)
            }
            val amp = if (index == 0) rawAmp * (0.68f + 0.16f * markerHash01(b, index, CH_PEAK_Y)) else rawAmp
            return cy + if (top) -amp else amp
        }
        var prevY = vertexY(0, !startUp)
        for (i in 0 until MARKER_MAX_STROKES_PER_BAND) {
            val up = ((i and 1) == 0) == startUp
            val dx = step * when {
                up -> 1.22f + 0.36f * markerHashSigned(b, i, CH_DX)
                i > 0 && markerHash01(b, i, CH_BACKTRACK) < 0.18f -> -0.08f + 0.24f * markerHash01(b, i, CH_DX)
                else -> 0.78f + 0.38f * markerHashSigned(b, i, CH_DX)
            }
            val next = cursor + dx
            val reachesEdge = dx > 0f && next >= span
            val u = if (reachesEdge) (span - cursor) / dx else 1f
            if (reachesEdge && u < 0.15f && band.count >= 3) return

            val s = band.strokes[band.count]
            s.index = i
            s.isUp = up
            s.p0x = startX + cursor
            s.p0y = prevY
            if (i > 0) {
                s.p0x += 0.065f * nib * markerHashSigned(b, i, CH_TURN_OX)
                s.p0y += 0.045f * nib * markerHashSigned(b, i, CH_TURN_OY)
            }
            s.p3x = startX + next
            s.p3y = vertexY(i + 1, up)
            cursor = next
            prevY = s.p3y
            val bias = if (up) 0.048f else -0.048f
            if (!s.setWristArc(
                    0.30f + 0.06f * markerHash01(b, i, CH_BOW1), 0.64f + 0.06f * markerHash01(b, i, CH_BOW2),
                    bias + 0.045f * markerHashSigned(b, i, CH_BOW1), bias + 0.045f * markerHashSigned(b, i, CH_BOW2),
                )) continue
            val pressure = markerHashSigned(b, i, CH_WIDTH)
            val ink = markerHashSigned(b, i, CH_ALPHA)
            s.strokeWidth = nib * ((if (up) 0.91f else 1.06f) + 0.08f * pressure)
            s.alphaScale = if (up) 0.94f + 0.05f * ink else 1.05f + 0.04f * ink
            s.dryAlphaScale = if (up) 1.15f else 0.55f
            band.count++
            if (reachesEdge) {
                // Keep the original normal so a growing stroke's fiber lanes stay in place.
                if (u < 1f) s.setSubCubic(s, 0f, u.coerceAtLeast(0.15f))
                return
            }
        }
        if (cursor < span) {
            val scale = span / cursor.coerceAtLeast(1e-4f)
            for (i in 0 until band.count) band.strokes[i].stretchX(startX, scale)
        }
    }

    private val swatchX = floatArrayOf(-0.39f, -0.29f, -0.24f, -0.10f, -0.05f, 0.08f, 0.14f, 0.26f, 0.30f, 0.39f)
    private val swatchY = floatArrayOf(0.22f, -0.26f, 0.27f, -0.32f, 0.23f, -0.29f, 0.28f, -0.24f, 0.25f, -0.16f)

    private fun fillMarkerSwatch(width: Float, height: Float, band: MarkerBandBuffer) {
        band.nibWidth = (height * 0.205f).coerceAtLeast(1f)
        band.count = 0
        for (i in 0 until swatchX.size - 1) {
            val s = band.strokes[band.count]
            s.index = i
            s.isUp = (i and 1) == 0
            s.p0x = swatchX[i] * width
            s.p0y = swatchY[i] * height
            s.p3x = swatchX[i + 1] * width
            s.p3y = swatchY[i + 1] * height
            val bow = if (s.isUp) 0.06f else -0.055f
            if (!s.setWristArc(0.32f, 0.68f, bow, bow)) continue
            s.strokeWidth = band.nibWidth * if (s.isUp) 0.92f else 1.07f
            s.alphaScale = if (s.isUp) 0.94f else 1.05f
            s.dryAlphaScale = if (s.isUp) 1.15f else 0.55f
            band.count++
        }
    }

    inline fun wetMarkerFibers(b: Int, s: MarkerStrokeBuffer, append: (Float, Float, Float, Float) -> Unit) {
        val i = s.index
        val w = s.strokeWidth
        val left = (-0.26f + 0.04f * markerHashSigned(b, i, CH_WET_OFF)) * w
        val middle = (0.02f + 0.04f * markerHashSigned(b, i + 17, CH_WET_OFF)) * w
        val right = (0.25f + 0.04f * markerHashSigned(b, i + 31, CH_WET_OFF)) * w
        val stagger = 0.025f * markerHashSigned(b, i + 47, CH_WET_OFF)
        append(0.04f + stagger, 0.90f - stagger, left, left + 0.025f * w)
        append(0.08f - stagger, 0.95f + stagger, middle, middle - 0.020f * w)
        append(0.12f + stagger, 0.86f - stagger, right, right + 0.015f * w)
    }

    inline fun dryMarkerFibers(
        b: Int, s: MarkerStrokeBuffer, swatch: Boolean, append: (Float, Float, Float) -> Unit,
    ) {
        val i = s.index
        val first = (-0.28f + 0.10f * markerHash01(b, i + 23, CH_DRY_OFF)) * s.strokeWidth
        val firstStart = 0.14f + 0.10f * markerHash01(b, i, CH_DRY_OFF)
        append(firstStart, firstStart + 0.22f + 0.10f * markerHash01(b, i + 11, CH_DRY_OFF), first)
        val second = (0.26f + 0.10f * markerHash01(b, i + 67, CH_DRY_OFF)) * s.strokeWidth
        val secondStart = 0.40f + 0.10f * markerHash01(b, i + 37, CH_DRY_OFF)
        append(secondStart, secondStart + 0.21f + 0.11f * markerHash01(b, i + 53, CH_DRY_OFF), second)
        if (!swatch) {
            val flankSign = if ((i and 1) == 0) 1f else -1f
            val flank = flankSign * (0.34f + 0.04f * markerHash01(b, i + 83, CH_DRY_OFF)) * s.strokeWidth
            val flankStart = 0.58f + 0.08f * markerHash01(b, i + 97, CH_DRY_OFF)
            append(flankStart, flankStart + 0.20f + 0.09f * markerHash01(b, i + 101, CH_DRY_OFF), flank)
        }
    }

    fun markerRibbonStartsLate(b: Int, i: Int) = markerHash01(b, i, CH_RIBBON_STAGGER) < 0.5f

    fun markerTurnSharpness(b: Int, s: MarkerStrokeBuffer, next: MarkerStrokeBuffer): Float {
        // Rotating both unit directions to their normals preserves the cosine of the turn.
        val cosine = s.nx * next.nx + s.ny * next.ny
        val reversal = ((-cosine - 0.60f) / 0.40f).coerceIn(0f, 1f)
        return 0.80f * reversal + 0.20f * markerHash01(b, s.index, CH_TURN_DWELL)
    }

    data class Lattice(val dx: Float, val dy: Float, val symbolSize: Float)

    fun dots(w: Float, h: Float, swatch: Boolean = false): Lattice {
        val dx = if (swatch) h * 0.42f else (3.4f * sqrt(minOf(w, h))).coerceIn(12f, 140f)
        return Lattice(dx, 0.834f * dx, 0.192f * dx)
    }

    fun hearts(w: Float, h: Float, swatch: Boolean = false): Lattice {
        val dx = if (swatch) h * 0.48f else (3.8f * sqrt(minOf(w, h))).coerceIn(14f, 152f)
        return Lattice(dx, 0.85f * dx, (if (swatch) 0.44f else 0.42f) * dx)
    }

    /** Emit visible centers, relative to the ROI center, including partially clipped edge symbols. */
    inline fun forEachCenter(w: Float, h: Float, lattice: Lattice, reach: Float, draw: (Float, Float) -> Unit) {
        val (dx, dy) = lattice
        val rows = floor((h * 0.5f + reach) / dy).toInt()
        val halfWidth = w * 0.5f + reach
        for (row in -rows..rows) {
            val shift = if ((row and 1) == 0) 0f else 0.5f * dx
            val first = ceil((-halfWidth - shift) / dx).toInt()
            val last = floor((halfWidth - shift) / dx).toInt()
            for (col in first..last) draw(col * dx + shift, row * dy)
        }
    }

    enum class BandAidMode { WIDE, TALL, CROSSED }
    data class BandAidLayout(val mode: BandAidMode, val length: Float, val thickness: Float)

    fun bandAidLayout(w: Float, h: Float): BandAidLayout {
        val aspect = w / h
        if (aspect >= 1.5f || aspect <= 0.667f) {
            val short = minOf(w, h)
            val thickness = short * 0.86f
            return BandAidLayout(
                if (aspect >= 1.5f) BandAidMode.WIDE else BandAidMode.TALL,
                (maxOf(w, h) - short * 0.14f).coerceAtLeast(thickness * 1.35f), thickness,
            )
        }
        val short = minOf(w, h)
        return BandAidLayout(BandAidMode.CROSSED, short, short * 0.34f)
    }

    data class BandAidDetails(
        val padWidth: Float, val padHeight: Float, val padRadius: Float, val dotRadius: Float,
        val columns: Int, val firstX: Float, val pitch: Float,
    )

    fun bandAidDetails(length: Float, thickness: Float): BandAidDetails {
        val padHeight = thickness * 0.72f
        // At the wide/tall threshold and in tiny swatches the nominal minima can exceed the caps.
        val padWidthCap = minOf(length * 0.42f, thickness * 1.65f)
        val padWidth = (length * 0.30f).coerceIn(minOf(thickness * 0.72f, padWidthCap), padWidthCap)
        val padRadius = (thickness * 0.14f).coerceIn(minOf(2f, padHeight * 0.35f), padHeight * 0.35f)
        val wingStart = padWidth * 0.5f + thickness * 0.14f
        val wingEnd = length * 0.5f - thickness * 0.28f
        val span = wingEnd - wingStart
        val pitch = thickness * 0.24f
        val columns = if (span > 0f) floor(span / pitch).toInt() + 1 else 0
        val firstX = if (columns > 0) wingStart + (span - (columns - 1) * pitch) * 0.5f else wingStart
        return BandAidDetails(padWidth, padHeight, padRadius,
            (thickness * 0.048f).coerceIn(1f, 5.5f), columns, firstX, pitch)
    }
}

/**
 * Creative effects only implement the centered motif. This base supplies an opaque, clipped
 * backdrop and source-pixel coordinates so zooming a preview scales the same art as the export.
 */
abstract class CreativeRedactionStyle(
    final override val id: String,
    @get:StringRes final override val labelRes: Int,
    private val background: Int,
) : RedactionStyleRenderer {
    init { require(background ushr 24 == 255) }
    final override val category = RedactionCategory.CUTE
    private val backdrop by lazy { fillPaint(background) }

    final override fun renderMask(canvas: Canvas, targetRect: RectF, source: Bitmap, sourceRect: Rect) {
        draw(canvas, targetRect.left, targetRect.top, targetRect.right, targetRect.bottom,
            sourceRect.width().toFloat(), sourceRect.height().toFloat(), swatch = false)
    }

    final override fun renderSwatch(canvas: Canvas, width: Float, height: Float) {
        draw(canvas, 0f, 0f, width, height, width, height, swatch = true)
    }

    private fun draw(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        width: Float, height: Float, swatch: Boolean,
    ) {
        if (width <= 0f || height <= 0f) return
        canvas.clipped(left, top, right, bottom) {
            canvas.drawRect(left, top, right, bottom, backdrop)
            canvas.translate((left + right) * 0.5f, (top + bottom) * 0.5f)
            canvas.scale((right - left) / width, (bottom - top) / height)
            drawMotif(canvas, width, height, swatch)
        }
    }

    protected abstract fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean)
}

/** A staggered lattice of dots. Register another colorway by supplying its backdrop and ink. */
class PolkaDotRedactionStyle(
    id: String, @StringRes labelRes: Int, background: Int, private val dotColor: Int = 0xFFFFFFFF.toInt(),
) : CreativeRedactionStyle(id, labelRes, background) {
    private val dots by lazy { fillPaint(dotColor, antialias = true) }

    override fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean) {
        val lattice = RedactionPatternMath.dots(width, height, swatch)
        RedactionPatternMath.forEachCenter(width, height, lattice, lattice.symbolSize) { x, y ->
            canvas.drawCircle(x, y, lattice.symbolSize, dots)
        }
    }
}

/** Reuses a unit heart at every lattice point. The palette is independent of the tiling geometry. */
class TiledHeartsRedactionStyle(
    id: String, @StringRes labelRes: Int, background: Int, private val heartColor: Int,
) : CreativeRedactionStyle(id, labelRes, background) {
    private val ink by lazy { fillPaint(heartColor, antialias = true) }
    private val heart by lazy {
        Path().apply {
            moveTo(0f, -0.22f)
            cubicTo(0.14f, -0.50f, 0.52f, -0.44f, 0.50f, -0.10f)
            cubicTo(0.49f, 0.16f, 0.22f, 0.34f, 0f, 0.48f)
            cubicTo(-0.22f, 0.34f, -0.49f, 0.16f, -0.50f, -0.10f)
            cubicTo(-0.52f, -0.44f, -0.14f, -0.50f, 0f, -0.22f)
            close()
        }
    }

    override fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean) {
        val lattice = RedactionPatternMath.hearts(width, height, swatch)
        RedactionPatternMath.forEachCenter(width, height, lattice, lattice.symbolSize * 0.52f) { x, y ->
            canvas.withTranslation(x, y) {
                scale(lattice.symbolSize, lattice.symbolSize)
                drawPath(heart, ink)
            }
        }
    }
}

/** One vector bandage for strips and swatches, or a crossed pair for near-square regions. */
class BandAidRedactionStyle(id: String, @StringRes labelRes: Int) :
    CreativeRedactionStyle(id, labelRes, 0xFFFBF0CC.toInt()) {
    override fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean) {
        if (swatch) {
            canvas.rotate(-18f)
            drawBandAid(canvas, width * 0.82f, height * 0.44f)
            return
        }
        val (mode, length, thickness) = RedactionPatternMath.bandAidLayout(width, height)
        when (mode) {
            RedactionPatternMath.BandAidMode.WIDE -> drawBandAid(canvas, length, thickness)
            RedactionPatternMath.BandAidMode.TALL -> {
                canvas.rotate(90f)
                drawBandAid(canvas, length, thickness)
            }
            RedactionPatternMath.BandAidMode.CROSSED -> {
                canvas.rotate(38f)
                drawBandAid(canvas, length, thickness)
                canvas.rotate(-76f)
                val radius = thickness * 0.5f
                val offset = thickness * 0.06f
                canvas.drawRoundRect(-length / 2f, -radius + offset, length / 2f, radius + offset,
                    radius, radius, fillPaint(0x269C7428, antialias = true))
                drawBandAid(canvas, length, thickness)
            }
        }
    }

    /** All coordinates here are local to the strip. The caller places and rotates the canvas. */
    private fun drawBandAid(canvas: Canvas, length: Float, thickness: Float) {
        val detail = RedactionPatternMath.bandAidDetails(length, thickness)
        val radius = thickness * 0.5f
        val halfLength = length * 0.5f
        val ink = fillPaint(0xFFF4D584.toInt(), antialias = true)
        canvas.drawRoundRect(-halfLength, -radius, halfLength, radius, radius, radius, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = (thickness * 0.055f).coerceIn(1f, 5f)
        ink.color = 0xFFD1A856.toInt()
        canvas.drawRoundRect(-halfLength, -radius, halfLength, radius, radius, radius, ink)

        val padX = detail.padWidth * 0.5f
        val padY = detail.padHeight * 0.5f
        val padR = detail.padRadius
        ink.style = Paint.Style.FILL
        ink.color = 0xFFFFF9EC.toInt()
        canvas.drawRoundRect(-padX, -padY, padX, padY, padR, padR, ink)
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = (thickness * 0.035f).coerceIn(0.8f, 3.5f)
        ink.color = 0xFFE3C37A.toInt()
        canvas.drawRoundRect(-padX, -padY, padX, padY, padR, padR, ink)
        if (thickness >= 32f) {
            val inset = thickness * 0.08f
            ink.pathEffect = DashPathEffect(floatArrayOf(thickness * 0.07f, thickness * 0.06f), 0f)
            ink.strokeWidth = thickness * 0.025f
            ink.color = 0xFFE7CC8C.toInt()
            val innerR = (padR - inset).coerceAtLeast(0f)
            canvas.drawRoundRect(-padX + inset, -padY + inset, padX - inset, padY - inset, innerR, innerR, ink)
            ink.pathEffect = null
        }

        ink.style = Paint.Style.FILL
        ink.color = 0xFFCDA24D.toInt()
        val y = thickness * 0.18f
        for (col in 0 until detail.columns) {
            val x = detail.firstX + col * detail.pitch
            canvas.drawCircle(x, y, detail.dotRadius, ink)
            canvas.drawCircle(x, -y, detail.dotRadius, ink)
            canvas.drawCircle(-x, y, detail.dotRadius, ink)
            canvas.drawCircle(-x, -y, detail.dotRadius, ink)
        }
    }
}

class MarkerScribbleRedactionStyle(
    id: String,
    @StringRes labelRes: Int,
    background: Int = RedactionPatternMath.MARKER_PAPER_BG,
    private val inkColor: Int = RedactionPatternMath.MARKER_INK_BODY,
    private val bleedColor: Int = RedactionPatternMath.MARKER_INK_BLEED,
    private val wetFiberColor: Int = RedactionPatternMath.MARKER_INK_FIBER_WET,
    private val dryFiberColor: Int = RedactionPatternMath.MARKER_INK_FIBER_DRY,
    private val poolColor: Int = RedactionPatternMath.MARKER_INK_POOL,
) : CreativeRedactionStyle(id, labelRes, background) {
    private class MarkerScratch {
        val band = MarkerBandBuffer()
        val path = Path()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fiber = MarkerCubic()

        fun appendStroke(s: MarkerCubic) {
            path.moveTo(s.p0x, s.p0y)
            path.cubicTo(s.p1x, s.p1y, s.p2x, s.p2y, s.p3x, s.p3y)
        }

        private fun offsetSubCubic(s: MarkerStrokeBuffer, t0: Float, t1: Float, start: Float, end: Float) {
            fiber.setSubCubic(s, t0, t1)
            // A linearly changing offset has cubic control values at thirds of its span.
            val delta = (end - start) / 3f
            val d1 = start + delta
            val d2 = end - delta
            fiber.p0x += s.nx * start
            fiber.p0y += s.ny * start
            fiber.p1x += s.nx * d1
            fiber.p1y += s.ny * d1
            fiber.p2x += s.nx * d2
            fiber.p2y += s.ny * d2
            fiber.p3x += s.nx * end
            fiber.p3y += s.ny * end
        }

        fun appendOffsetStroke(s: MarkerStrokeBuffer, t0: Float, t1: Float, offset: Float) {
            offsetSubCubic(s, t0, t1, offset, offset)
            appendStroke(fiber)
        }

        fun appendTaperedFiber(s: MarkerStrokeBuffer, t0: Float, t1: Float, start: Float, end: Float, width: Float) {
            offsetSubCubic(s, t0, t1, start, end)
            // Both edges meet at each end and reach the requested width halfway along the fiber.
            val dx = s.nx * width * (2f / 3f)
            val dy = s.ny * width * (2f / 3f)
            path.moveTo(fiber.p0x, fiber.p0y)
            path.cubicTo(fiber.p1x + dx, fiber.p1y + dy, fiber.p2x + dx, fiber.p2y + dy, fiber.p3x, fiber.p3y)
            path.cubicTo(fiber.p2x - dx, fiber.p2y - dy, fiber.p1x - dx, fiber.p1y - dy, fiber.p0x, fiber.p0y)
            path.close()
        }

        fun drawRibbon(canvas: Canvas, s: MarkerStrokeBuffer, start: Float, offset: Float, width: Float, alpha: Int) {
            path.rewind()
            appendOffsetStroke(s, start, start + 0.985f, offset * s.strokeWidth)
            paint.strokeWidth = width * s.strokeWidth
            paint.alpha = alpha
            canvas.drawPath(path, paint)
        }
    }

    private val scratch = ThreadLocal.withInitial { MarkerScratch() }

    override fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean) {
        val mode = RedactionPatternMath.markerMode(width, height, swatch)
        // CreativeRedactionStyle saves and restores the canvas around this centered motif.
        if (mode == MarkerLayoutMode.VERTICAL_COLUMN) canvas.rotate(90f)
        val brush = checkNotNull(scratch.get())
        RedactionPatternMath.forEachMarkerBand(width, height, swatch, mode, brush.band) { b ->
            val detailed = minOf(width, height) >= 11f && brush.band.nibWidth >= RedactionPatternMath.MARKER_DETAIL_MIN_NIB
            brush.drawBand(canvas, b, swatch, detailed)
        }
    }

    private fun MarkerScratch.drawBand(canvas: Canvas, b: Int, swatch: Boolean, detailed: Boolean) {
        if (detailed) {
            path.rewind()
            for (i in 0 until band.count) appendStroke(band.strokes[i])
            paint.color = bleedColor
            paint.strokeWidth = band.nibWidth * 1.06f
            canvas.drawPath(path, paint)
        }
        for (i in 0 until band.count) {
            val s = band.strokes[i]
            paint.color = inkColor
            if (!detailed) {
                path.rewind()
                appendStroke(s)
                paint.alpha = (Color.alpha(inkColor) * s.alphaScale).roundToInt().coerceIn(140, 232)
                paint.strokeWidth = s.strokeWidth
                canvas.drawPath(path, paint)
                continue
            }

            val start = if (RedactionPatternMath.markerRibbonStartsLate(b, i)) 0.015f else 0f
            drawRibbon(canvas, s, start, -0.105f, 0.79f, (0x9C * s.alphaScale).roundToInt().coerceIn(110, 185))
            drawRibbon(canvas, s, 0.015f - start, 0.105f, 0.76f, (0x94 * s.alphaScale).roundToInt().coerceIn(104, 178))

            path.rewind()
            val grooveWidth = s.strokeWidth * if (swatch) 0.11f else 0.095f
            RedactionPatternMath.wetMarkerFibers(b, s) { t0, t1, d0, d1 ->
                appendTaperedFiber(s, t0, t1, d0, d1, grooveWidth)
            }
            paint.style = Paint.Style.FILL
            paint.color = wetFiberColor
            canvas.drawPath(path, paint)

            path.rewind()
            val dryWidth = s.strokeWidth * if (swatch) 0.060f else 0.048f
            RedactionPatternMath.dryMarkerFibers(b, s, swatch) { t0, t1, offset ->
                appendTaperedFiber(s, t0, t1, offset, offset, dryWidth)
            }
            paint.color = dryFiberColor
            paint.alpha = (Color.alpha(dryFiberColor) * s.dryAlphaScale).roundToInt().coerceAtMost(255)
            canvas.drawPath(path, paint)
            paint.style = Paint.Style.STROKE

            if (i < band.count - 1) {
                val sharpness = RedactionPatternMath.markerTurnSharpness(b, s, band.strokes[i + 1])
                path.rewind()
                appendOffsetStroke(s, 0.93f - 0.06f * sharpness, 1f, 0f)
                paint.color = poolColor
                paint.alpha = (Color.alpha(poolColor) * (0.70f + 0.55f * sharpness)).roundToInt().coerceAtMost(255)
                paint.strokeWidth = s.strokeWidth * (0.58f + 0.18f * sharpness)
                canvas.drawPath(path, paint)
            }
        }
    }
}
