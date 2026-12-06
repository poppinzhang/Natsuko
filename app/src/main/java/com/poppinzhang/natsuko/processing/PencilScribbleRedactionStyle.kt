package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.Shader
import androidx.annotation.StringRes
import com.poppinzhang.natsuko.processing.PencilScribbleMath.PencilMetrics
import com.poppinzhang.natsuko.processing.PencilScribbleMath.Quadratic
import com.poppinzhang.natsuko.processing.PencilScribbleMath.Sweep
import com.poppinzhang.natsuko.processing.PencilScribbleMath.SweepLeg
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

class PencilScribbleRedactionStyle(id: String, @StringRes labelRes: Int) :
    CreativeRedactionStyle(id, labelRes, PencilScribbleMath.BACKGROUND_ARGB) {

    private class Tiles {
        private fun bitmap(pixels: IntArray): Bitmap {
            val size = PencilScribbleMath.TILE_SIZE
            return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
        }

        val paper = bitmap(PencilScribbleMath.paperToothTile())
        val smudge = bitmap(PencilScribbleMath.graphiteSmudgeTile())
        val medium = bitmap(PencilScribbleMath.graphiteMediumTile())
        val dark = bitmap(PencilScribbleMath.graphiteDarkTile())
        val dry = bitmap(PencilScribbleMath.graphiteDryTile())
    }

    private val tiles by lazy { Tiles() }
    private val scratch = ThreadLocal.withInitial { DrawScratch(tiles) }

    override fun drawMotif(canvas: Canvas, width: Float, height: Float, swatch: Boolean) {
        val draw = checkNotNull(scratch.get())
        if (swatch) draw.swatch(canvas, width, height) else draw.mask(canvas, width, height)
    }

    /** Only the immutable bitmaps are shared between the preview and export threads. */
    private class DrawScratch(tiles: Tiles) {
        private fun repeat(bitmap: Bitmap) = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            filterMode = BitmapShader.FILTER_MODE_NEAREST
        }

        private val paper = repeat(tiles.paper)
        private val smudge = repeat(tiles.smudge)
        private val medium = repeat(tiles.medium)
        private val dark = repeat(tiles.dark)
        private val dry = repeat(tiles.dry)
        private val matrix = Matrix()
        private val path = Path()
        private val hairline = Path()
        private val measure = PathMeasure()
        private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val paperInk = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = paper }
        private val metrics = PencilMetrics()
        private val leg = SweepLeg()
        private val flick = Quadratic()
        private val flickCore = Quadratic()

        private fun position(shader: BitmapShader, scale: Float, phaseX: Float, phaseY: Float) {
            matrix.setScale(scale, scale)
            matrix.postTranslate(phaseX * scale, phaseY * scale)
            shader.setLocalMatrix(matrix)
        }

        private fun drawPaper(canvas: Canvas, w: Float, h: Float, scale: Float) {
            position(paper, scale, 0f, 0f)
            canvas.drawRect(-w * 0.5f, -h * 0.5f, w * 0.5f, h * 0.5f, paperInk)
        }

        private fun useLead(shader: BitmapShader, scale: Float, phaseX: Float, phaseY: Float) {
            position(shader, scale, phaseX, phaseY)
            ink.shader = shader
        }

        private fun stroke(canvas: Canvas, width: Float, alpha: Int) {
            ink.strokeWidth = width
            ink.alpha = alpha
            canvas.drawPath(path, ink)
        }

        fun mask(canvas: Canvas, w: Float, h: Float) {
            PencilScribbleMath.metrics(w, h, metrics)
            val sw = metrics.strokeWidth
            val grainScale = (0.55f + 0.16f * sqrt(sw)).coerceIn(0.65f, 1.85f)
            drawPaper(canvas, w, h, (0.65f + 0.18f * sqrt(sw)).coerceIn(0.75f, 2f))

            useLead(smudge, grainScale, 19f, 41f)
            drawSweep(canvas, w, h, Sweep.SMUDGE)
            position(dry, grainScale, 53f, 11f)
            useLead(medium, grainScale, 0f, 0f)
            drawSweep(canvas, w, h, Sweep.PRIMARY)
            useLead(medium, grainScale, 37f, 23f)
            drawSweep(canvas, w, h, Sweep.SECONDARY)
            useLead(dark, grainScale, 71f, 53f)
            drawSweep(canvas, w, h, Sweep.HEAVY)

            for (k in 0 until ceil(metrics.strayCountRaw).toInt()) {
                val lead = when (k % 3) {
                    0 -> medium
                    1 -> dark
                    else -> dry
                }
                useLead(lead, grainScale, 17f + k, 67f)
                val fade = PencilScribbleMath.legFade(k, metrics.strayCountRaw)
                val width = sw * if (lead === dry) 0.54f else 0.72f
                PencilScribbleMath.strayFlick(w, h, k, sw, flick)
                drawFlick(canvas, flick, width * 0.52f, 0.66f * fade)
                flick.subcurve(0.16f, 0.84f, flickCore)
                drawFlick(canvas, flickCore, width, 0.92f * fade)
            }
        }

        private fun drawSweep(canvas: Canvas, w: Float, h: Float, pass: Sweep) {
            val lead = ink.shader
            PencilScribbleMath.buildSweepLegs(w, h, metrics, pass, leg) { i, curve ->
                path.rewind()
                path.moveTo(curve.start.x, curve.start.y)
                curve.forEachCubic(path::cubicTo)
                if ((pass == Sweep.PRIMARY && i % 2 == 1) || (pass == Sweep.HEAVY && i % 3 == 2)) {
                    measure.setPath(path, false)
                    val length = measure.length
                    hairline.rewind()
                    measure.getSegment(length * 0.07f, length * 0.93f, hairline, true)
                    hairline.offset(0f, (if (i % 4 < 2) 0.68f else -0.68f) * metrics.strokeWidth)
                    ink.shader = dry
                    ink.strokeWidth = 0.45f * metrics.strokeWidth
                    ink.alpha = (220f * curve.alpha).roundToInt()
                    canvas.drawPath(hairline, ink)
                }
                ink.shader = lead
                stroke(canvas, curve.width, (255f * curve.alpha).roundToInt())
            }
        }

        private fun drawFlick(canvas: Canvas, curve: Quadratic, width: Float, alpha: Float) {
            path.rewind()
            path.moveTo(curve.start.x, curve.start.y)
            path.quadTo(curve.control.x, curve.control.y, curve.end.x, curve.end.y)
            stroke(canvas, width, (255f * alpha).roundToInt())
        }

        /** The swatch has a fixed composition so its smaller strokes remain legible in the picker. */
        fun swatch(canvas: Canvas, w: Float, h: Float) {
            val sw = h * 0.032f
            val grainScale = (0.55f + 0.08f * sqrt(h)).coerceIn(0.60f, 1.35f)
            drawPaper(canvas, w, h, (0.65f + 0.08f * sqrt(h)).coerceIn(0.70f, 1.40f))

            useLead(smudge, grainScale, 19f, 41f)
            drawSwatchSweep(canvas, w, h, Sweep.SMUDGE, h * 0.085f, 255)
            useLead(medium, grainScale, 0f, 0f)
            drawSwatchSweep(canvas, w, h, Sweep.PRIMARY, sw, 245)
            useLead(medium, grainScale, 37f, 23f)
            drawSwatchSweep(canvas, w, h, Sweep.SECONDARY, sw * 0.85f, 215)
            useLead(dark, grainScale, 71f, 53f)
            drawSwatchSweep(canvas, w, h, Sweep.HEAVY, sw * 1.12f, 255)

            useLead(dry, grainScale, 17f, 67f)
            path.rewind()
            path.moveTo(-0.22f, -0.34f)
            path.quadTo(0.07f, -0.28f, 0.37f, -0.30f)
            path.moveTo(0.09f, 0.01f)
            path.quadTo(0.26f, -0.02f, 0.44f, -0.035f)
            path.moveTo(-0.43f, 0.29f)
            path.quadTo(-0.24f, 0.26f, -0.03f, 0.32f)
            swatchStroke(canvas, w, h, sw * 0.58f, 220)
        }

        private fun drawSwatchSweep(canvas: Canvas, w: Float, h: Float, pass: Sweep, width: Float, alpha: Int) {
            path.rewind()
            PencilScribbleMath.buildSwatchLegs(pass, leg) { curve ->
                if (!curve.connected) path.moveTo(curve.start.x, curve.start.y)
                curve.forEachCubic(path::cubicTo)
            }
            swatchStroke(canvas, w, h, width, alpha)
        }

        private fun swatchStroke(canvas: Canvas, w: Float, h: Float, width: Float, alpha: Int) {
            matrix.setScale(w, h)
            path.transform(matrix)
            stroke(canvas, width, alpha)
        }
    }
}
