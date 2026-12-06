package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect as CanvasRect
import androidx.compose.ui.graphics.Color as OutlineColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntRect
import androidx.core.graphics.withSave
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer
import com.poppinzhang.natsuko.processing.SolidRedactionStyle
import kotlin.math.roundToInt

/** Project a mask and prepare its trajectory once per edit or viewport change. */
internal open class ReviewMask(
    val region: IntRect,
    val bounds: CanvasRect,
    val style: RedactionStyleRenderer,
    val index: Int?,
) {
    val filterKey = style.id to region
    val isSubpixel get() = bounds.width < 1f || bounds.height < 1f
}

internal class PenDrawMask(val entry: ActiveEnter, bounds: CanvasRect, style: RedactionStyleRenderer) :
    ReviewMask(entry.rect, bounds, style, entry.boundIndex) {
    val path = if (isSubpixel) null else RedactionStrokeGeometry.buildPenDrawPath(bounds, entry.direction)
    val phase = PenDrawPhase()
}

internal class EraserWipeMask(val exit: ActiveExit<RedactionStyleRenderer>, bounds: CanvasRect, density: Float) :
    ReviewMask(exit.rect, bounds, exit.style, null) {
    val path = if (isSubpixel) null else RedactionStrokeGeometry.buildEraserWipePath(bounds)
    val crumbs = RedactionStrokeGeometry.generateEraserCrumbs(region, bounds, density)
    val phase = EraserWipePhase()
}

/** UI-thread drawing tools. Native scratch objects and glyph outlines are shared by all masks. */
internal class RedactionMotionDrawer(checker: Shader) {
    private val strokePath = Path()
    private val target = RectF()
    private val layerBounds = RectF()
    private val pixels = Rect()
    private val imageTarget = RectF()
    private val checkerPaint = Paint().apply { shader = checker }
    private val bitmapPaint = Paint()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val alphaMaskPaint = roundStroke()
    private val srcInLayerPaint = Paint().apply { blendMode = BlendMode.SRC_IN }
    private val layerPaint = Paint()
    private val erasePaint = roundStroke().apply {
        color = Color.BLACK
        blendMode = BlendMode.DST_OUT
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sample = StrokeSample()
    private val crumb = EraserCrumbState()

    private fun roundStroke() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private fun ink(color: Int, opacity: Float = 1f): Paint = fillPaint.apply {
        this.color = color
        alpha = (Color.alpha(color) * opacity).roundToInt()
    }

    private fun setTarget(mask: ReviewMask) = with(mask.bounds) { target.set(left, top, right, bottom) }

    private fun boundLayer(view: RedactionViewport): Boolean {
        target.roundOut(pixels)
        layerBounds.set(pixels)
        return layerBounds.intersect(0f, 0f, view.width, view.height)
    }

    private fun prefix(path: RedactionStrokePath, progress: Float): Path {
        strokePath.rewind()
        path.forEachPrefixSegment(progress, { strokePath.moveTo(it.x, it.y) }, { strokePath.lineTo(it.x, it.y) })
        return strokePath
    }

    fun drawStyledMask(canvas: Canvas, mask: ReviewMask, source: Bitmap, view: RedactionViewport, filtered: Bitmap?) {
        setTarget(mask)
        canvas.withSave {
            if (clipRect(target)) drawContent(this, mask, source, view, filtered)
        }
    }

    /** Same pixels, checker alignment, and source-space pattern coordinates for all three motion states. */
    private fun drawContent(canvas: Canvas, mask: ReviewMask, source: Bitmap, view: RedactionViewport, filtered: Bitmap?) {
        if (mask.style.usesSourcePixels) {
            if (filtered == null) {
                canvas.drawRect(target, ink(Color.BLACK))
            } else {
                if (source.hasAlpha()) canvas.drawRect(target, checkerPaint)
                bitmapPaint.isFilterBitmap = mask.style.id != "blur_mosaic"
                canvas.drawBitmap(filtered, null, target, bitmapPaint)
            }
        } else {
            val r = mask.region
            pixels.set(r.left, r.top, r.right, r.bottom)
            imageTarget.set(pixels)
            canvas.withSave {
                translate(view.imageRect.left, view.imageRect.top)
                scale(view.scale, view.scale)
                mask.style.renderMask(this, imageTarget, source, pixels)
            }
        }
    }

    fun drawPenDrawMask(canvas: Canvas, mask: PenDrawMask, source: Bitmap, view: RedactionViewport, filtered: Bitmap?) {
        val phase = RedactionMotionTimeline.evaluatePenDraw(mask.entry.progress, mask.entry.fromDrag, mask.phase)
        val path = mask.path ?: return drawStyledMask(canvas, mask, source, view, filtered)
        setTarget(mask)
        val solid = mask.style as? SolidRedactionStyle
        canvas.withSave {
            if (!clipRect(target)) return
            if (phase.veilAlpha > 0.005f) {
                if (solid == null) {
                    drawRect(target, ink(Veil, 0.20f * phase.veilAlpha))
                } else {
                    if (Color.luminance(solid.argb) >= 0.85f) drawRect(target, ink(Veil, 0.14f * phase.veilAlpha))
                    drawRect(target, ink(solid.argb, 0.26f * phase.veilAlpha))
                }
            }
            if (phase.strokeProgress <= 0.001f) return
            val stroke = prefix(path, phase.strokeProgress)
            alphaMaskPaint.strokeWidth = path.strokeWidth
            alphaMaskPaint.color = solid?.argb ?: Color.WHITE
            if (solid != null) {
                drawPath(stroke, alphaMaskPaint)
            } else if (boundLayer(view)) {
                // Isolate the stroke's coverage, then composite the entire style through it.
                val outer = saveLayer(layerBounds, null)
                try {
                    drawPath(stroke, alphaMaskPaint)
                    val inner = saveLayer(layerBounds, srcInLayerPaint)
                    try {
                        drawContent(this, mask, source, view, filtered)
                    } finally {
                        restoreToCount(inner)
                    }
                } finally {
                    restoreToCount(outer)
                }
            }
        }
    }

    fun drawEraserWipeMask(canvas: Canvas, mask: EraserWipeMask, source: Bitmap, view: RedactionViewport, filtered: Bitmap?) {
        val phase = RedactionMotionTimeline.evaluateEraserWipe(mask.exit.progress, mask.phase)
        val path = mask.path ?: return
        setTarget(mask)
        if (phase.layerAlpha <= 0.005f || !boundLayer(view)) return
        layerPaint.alpha = (255f * phase.layerAlpha).roundToInt()
        val saved = canvas.saveLayer(layerBounds, if (phase.layerAlpha >= 0.999f) null else layerPaint)
        try {
            if (!canvas.clipRect(target)) return
            drawContent(canvas, mask, source, view, filtered)
            if (phase.scrubProgress > 0.001f) {
                erasePaint.strokeWidth = path.strokeWidth
                canvas.drawPath(prefix(path, phase.scrubProgress), erasePaint)
            }
        } finally {
            canvas.restoreToCount(saved)
        }
    }

    fun drawNestedInnerOutline(canvas: Canvas, rect: CanvasRect, layers: List<Pair<OutlineColor, Float>>, alpha: Float = 1f) {
        val maxDepth = minOf(rect.width, rect.height) / 6f
        if (maxDepth <= 0f || alpha <= 0.005f) return
        var total = 0f
        for (i in layers.indices) total += layers[i].second
        val scale = minOf(1f, maxDepth / total)
        canvas.withSave {
            clipRect(rect.left, rect.top, rect.right, rect.bottom)
            var depth = 0f
            for (i in layers.indices) {
                val (color, width) = layers[i]
                val stroke = width * scale
                val inset = depth + stroke / 2f
                outlinePaint.color = color.toArgb()
                outlinePaint.alpha = (color.alpha * alpha * 255f).roundToInt()
                outlinePaint.strokeWidth = stroke
                drawRect(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset, outlinePaint)
                depth += stroke
            }
        }
    }

    // Local coordinates are dp. The tip touches (0, 0) and the pen runs along its positive x-axis.
    private val nibSilhouette = Path().apply {
        moveTo(0f, 0f)
        lineTo(1.2f, -2.1f)
        lineTo(6f, -3.2f)
        lineTo(18f, -3.2f)
        quadTo(20f, -3.2f, 20f, -1.2f)
        lineTo(20f, 1.2f)
        quadTo(20f, 3.2f, 18f, 3.2f)
        lineTo(6f, 3.2f)
        lineTo(1.1f, 1.4f)
        close()
    }
    private val nibTip = Path().apply {
        moveTo(0f, 0f)
        lineTo(1.2f, -2.1f)
        lineTo(6.3f, -2.8f)
        lineTo(6.3f, 2.8f)
        lineTo(1.1f, 1.4f)
        close()
    }
    private val rimPaint = roundStroke()
    private fun rim(color: Int, width: Float, opacity: Float) = rimPaint.apply {
        this.color = color
        strokeWidth = width
        alpha = (Color.alpha(color) * opacity).roundToInt()
    }

    fun drawPenNibOverlay(canvas: Canvas, mask: PenDrawMask, density: Float) {
        val path = mask.path ?: return
        val phase = mask.phase
        if (phase.nibAlpha <= 0.005f) return
        path.sampleAt(phase.strokeProgress, sample)
        val tip = RedactionStrokeGeometry.computeNibPosition(mask.bounds, sample, path.strokeWidth, phase.nibLiftProgress, density)
        val scale = RedactionStrokeGeometry.computeGlyphScale(mask.bounds, density) * phase.nibScale
        drawNib(canvas, tip, density * scale, -38f + 6f * sample.tangent.x, phase.nibAlpha, mask.style)
    }

    fun drawLiveDragNib(canvas: Canvas, tip: Offset, scale: Float, style: RedactionStyleRenderer, density: Float) {
        drawNib(canvas, tip, density * scale * 0.8f, -38f, 0.82f, style)
    }

    private fun drawNib(canvas: Canvas, tip: Offset, scale: Float, angle: Float, alpha: Float, style: RedactionStyleRenderer) {
        canvas.withSave {
            translate(tip.x, tip.y)
            scale(scale, scale)
            drawOval(-2.6f, -0.8f, 4.3f, 1.8f, ink(Color.BLACK, 0.22f * alpha))
            rotate(angle)
            drawPath(nibSilhouette, rim(Ivory, 1.1f, 0.90f * alpha))
            drawPath(nibSilhouette, ink(Barrel, alpha))
            val tipColor = (style as? SolidRedactionStyle)?.argb ?: Felt
            drawPath(nibTip, ink(tipColor, alpha))
            if (Color.luminance(tipColor) >= 0.65f) drawPath(nibTip, rim(Barrel, 0.45f, 0.8f * alpha))
            drawLine(1.4f, -1.6f, 5.3f, -2.2f, rim(Color.WHITE, 0.55f, 0.46f * alpha))
            drawRect(5.7f, -3.05f, 7.5f, 3.05f, ink(Gold, alpha))
            drawLine(8.8f, -1.9f, 17.6f, -1.9f, rim(Color.WHITE, 0.7f, 0.16f * alpha))
        }
    }

    fun drawEraserCrumbs(canvas: Canvas, mask: EraserWipeMask, density: Float) {
        val path = mask.path ?: return
        for (i in mask.crumbs.indices) {
            val state = RedactionStrokeGeometry.evaluateEraserCrumb(
                mask.crumbs[i], path, mask.bounds, mask.exit.progress, density, crumb, sample,
            ) ?: continue
            canvas.withSave {
                translate(state.position.x, state.position.y)
                rotate(state.angleDeg)
                val x = state.lengthPx / 2f
                val r = state.thicknessPx / 2f
                drawRoundRect(-x, -r, x, r, r, r, ink(CrumbPink, state.alpha))
                drawRoundRect(-x, -r, x, r, r, r, rim(0x3D000000, 0.5f * density, state.alpha))
            }
        }
    }

    fun drawEraserOverlay(canvas: Canvas, mask: EraserWipeMask, density: Float) {
        val path = mask.path ?: return
        val phase = mask.phase
        val alpha = phase.eraserAlpha
        if (alpha <= 0.005f) return
        path.sampleAt(phase.scrubProgress, sample)
        val tip = RedactionStrokeGeometry.computeEraserPosition(
            mask.bounds, sample, phase.eraserDropProgress, phase.eraserLiftProgress, density,
        )
        val scale = density * RedactionStrokeGeometry.computeGlyphScale(mask.bounds, density) * phase.eraserScale
        canvas.withSave {
            translate(tip.x, tip.y)
            scale(scale, scale)
            drawOval(-2.4f, -1.2f, 7f, 1.9f, ink(Color.BLACK, 0.22f * alpha))
            rotate(-26f + 9f * sample.tangent.x)
            drawRoundRect(-0.7f, -10.5f, 18.3f, 0f, 2.4f, 2.4f, rim(Ivory, 1.8f, 0.95f * alpha))
            drawRoundRect(-0.7f, -10.5f, 18.3f, 0f, 2.4f, 2.4f, ink(Sleeve, alpha))
            withSave {
                clipRect(-1f, -11f, 7f, 0f)
                drawRoundRect(-0.7f, -10.5f, 18.3f, 0f, 2.4f, 2.4f, ink(Rubber, alpha))
                drawLine(1.2f, -9.1f, 6.7f, -9.1f, rim(Bevel, 1f, alpha))
            }
            drawRect(7f, -10.5f, 8.4f, 0f, ink(Ivory, alpha))
            drawLine(10.2f, -8.8f, 16.4f, -8.8f, rim(Gold, 0.65f, 0.68f * alpha))
            drawRoundRect(-0.7f, -10.5f, 18.3f, 0f, 2.4f, 2.4f, rim(Edge, 0.6f, alpha))
        }
    }

    private companion object {
        val Veil = 0xFF1C171B.toInt()
        val Ivory = 0xFFFFF9F6.toInt()
        val Felt = 0xFF3D2E39.toInt()
        val Gold = 0xFFE0C47B.toInt()
        val Barrel = 0xFF2E242B.toInt()
        val CrumbPink = 0xFFF2DCE0.toInt()
        val Edge = 0xFF231C20.toInt()
        val Rubber = 0xFFF4A7B3.toInt()
        val Bevel = 0xFFFCD7DD.toInt()
        val Sleeve = 0xFF3B2D38.toInt()
    }
}
