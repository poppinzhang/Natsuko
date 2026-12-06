package com.poppinzhang.natsuko.ui

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Rect as AndroidRect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.ProcessingProgress
import com.poppinzhang.natsuko.processing.BlackBorderBounds
import com.poppinzhang.natsuko.processing.CropBorderPreview
import java.text.NumberFormat
import kotlin.math.*

internal enum class BorderEdge { TOP, RIGHT, BOTTOM, LEFT }
internal data class BorderStrip(val edge: BorderEdge, val rect: Rect)

internal data class CropBorderStageLayout(
    val imageRect: Rect,
    val cropRect: Rect,
    val clampedBounds: BlackBorderBounds,
    val hasBorder: Boolean,
) {
    val isReady: Boolean get() = imageRect.width > 0f && imageRect.height > 0f
}

internal data class BorderShard(
    val edge: BorderEdge,
    val vertices: List<Offset>,
    val pivot: Offset,
    val srcRect: IntRect,
    val dstRect: Rect,
    val velocity: Offset,
    val gravity: Float,
    val rotationDeg: Float,
    val delay: Float,
    val accentArgb: Int,
)

internal data class ShardState(
    val dx: Float, val dy: Float, val rotationDeg: Float, val scale: Float, val alpha: Float, val rimAlpha: Float,
)

internal data class CropBorderPhase(
    val entryScale: Float, val traceProgress: Float, val traceAlpha: Float,
    val flash: Float, val breakProgress: Float, val isBreaking: Boolean,
)

internal object CropBorderTimeline {
    // Plus ~150 ms parent crossfade yields ~1.5 s total presentation.
    const val BORDER_DURATION_MS = 1340
    const val TRACE_ONLY_DURATION_MS = 1200

    fun durationMillis(hasBorder: Boolean): Int = if (hasBorder) BORDER_DURATION_MS else TRACE_ONLY_DURATION_MS

    fun evaluate(rawProgress: Float, hasBorder: Boolean): CropBorderPhase {
        val t = rawProgress.coerceIn(0f, 1f)
        val entryEnd = if (hasBorder) 0.12f else 0.13f
        val traceEnd = if (hasBorder) 0.55f else 0.72f
        val fadeIn = easeOut(((t - (entryEnd - 0.01f)) / 0.05f).coerceIn(0f, 1f))
        val fadeOut = 1f - easeInOut(((t - if (hasBorder) 0.59f else 0.77f) / 0.19f).coerceIn(0f, 1f))
        val flashStart = traceEnd - 0.025f
        val flash = if (t in flashStart..(flashStart + 0.11f)) {
            sin(((t - flashStart) / 0.11f) * PI).toFloat() * if (hasBorder) 1f else 0.72f
        } else 0f
        return CropBorderPhase(
            entryScale = 0.985f + 0.015f * easeOut((t / entryEnd).coerceIn(0f, 1f)),
            traceProgress = easeInOut(((t - entryEnd) / (traceEnd - entryEnd)).coerceIn(0f, 1f)),
            traceAlpha = (fadeIn * fadeOut).coerceIn(0f, 1f),
            flash = flash,
            breakProgress = if (hasBorder) ((t - traceEnd) / 0.35f).coerceIn(0f, 1f) else 0f,
            isBreaking = hasBorder && t >= traceEnd,
        )
    }

    private fun easeOut(x: Float): Float = 1f - (1f - x).pow(3)
    private fun easeInOut(x: Float): Float = if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).pow(3) / 2f
}

internal object CropBorderGeometry {
    internal val TRACE_COLORS = intArrayOf(
        0xFF4285F4.toInt(), 0xFF2DA8FF.toInt(), 0xFF34A853.toInt(),
        0xFFFBBC05.toInt(), 0xFFEA4335.toInt(), 0xFF8AB4F8.toInt(), 0xFF4285F4.toInt(),
    )
    internal val TRACE_STOPS = floatArrayOf(0f, 0.17f, 0.35f, 0.55f, 0.75f, 0.90f, 1f)
    private val SHARD_ACCENTS = intArrayOf(0xFF4285F4.toInt(), 0xFF34A853.toInt(), 0xFFFBBC05.toInt(), 0xFFEA4335.toInt())

    fun clampBounds(w: Int, h: Int, b: BlackBorderBounds): BlackBorderBounds {
        if (w <= 0 || h <= 0) return BlackBorderBounds(0, 0, 0, 0)
        val l = b.left.coerceIn(0, w)
        val t = b.top.coerceIn(0, h)
        val r = b.right.coerceIn(0, w)
        val bt = b.bottom.coerceIn(0, h)
        return if (r > l && bt > t) BlackBorderBounds(l, t, r, bt) else BlackBorderBounds(0, 0, w, h)
    }

    fun hasRemovableBorder(w: Int, h: Int, b: BlackBorderBounds): Boolean {
        val c = clampBounds(w, h, b)
        return w > 0 && h > 0 && (c.left > 0 || c.top > 0 || c.right < w || c.bottom < h)
    }

    fun computeLayout(
        sourceWidth: Int, sourceHeight: Int, bounds: BlackBorderBounds,
        canvasWidth: Float, canvasHeight: Float, margin: Float,
    ): CropBorderStageLayout {
        if (sourceWidth <= 0 || sourceHeight <= 0 || canvasWidth <= 0f || canvasHeight <= 0f) {
            return CropBorderStageLayout(Rect.Zero, Rect.Zero, BlackBorderBounds(0, 0, 0, 0), false)
        }
        val c = clampBounds(sourceWidth, sourceHeight, bounds)
        val hasBorder = c.left > 0 || c.top > 0 || c.right < sourceWidth || c.bottom < sourceHeight
        val padX = minOf(margin.coerceAtLeast(0f), canvasWidth * 0.12f)
        val padY = minOf(margin.coerceAtLeast(0f), canvasHeight * 0.12f)
        val scale = minOf((canvasWidth - 2f * padX).coerceAtLeast(1f) / sourceWidth, (canvasHeight - 2f * padY).coerceAtLeast(1f) / sourceHeight)
        val drawW = sourceWidth * scale
        val drawH = sourceHeight * scale
        val img = Rect((canvasWidth - drawW) / 2f, (canvasHeight - drawH) / 2f, (canvasWidth + drawW) / 2f, (canvasHeight + drawH) / 2f)
        val crop = Rect(
            img.left + (c.left.toFloat() / sourceWidth) * drawW, img.top + (c.top.toFloat() / sourceHeight) * drawH,
            img.left + (c.right.toFloat() / sourceWidth) * drawW, img.top + (c.bottom.toFloat() / sourceHeight) * drawH,
        )
        return CropBorderStageLayout(img, crop, c, hasBorder)
    }

    fun partitionBorderStrips(layout: CropBorderStageLayout, minPx: Float = 0.5f): List<BorderStrip> {
        if (!layout.isReady || !layout.hasBorder) return emptyList()
        val img = layout.imageRect
        val crop = layout.cropRect
        return buildList(4) {
            if (crop.top - img.top >= minPx) add(BorderStrip(BorderEdge.TOP, Rect(img.left, img.top, img.right, crop.top)))
            if (img.bottom - crop.bottom >= minPx) add(BorderStrip(BorderEdge.BOTTOM, Rect(img.left, crop.bottom, img.right, img.bottom)))
            if (crop.left - img.left >= minPx && crop.bottom > crop.top) add(BorderStrip(BorderEdge.LEFT, Rect(img.left, crop.top, crop.left, crop.bottom)))
            if (img.right - crop.right >= minPx && crop.bottom > crop.top) add(BorderStrip(BorderEdge.RIGHT, Rect(crop.right, crop.top, img.right, crop.bottom)))
        }
    }

    fun generateShards(
        layout: CropBorderStageLayout, bitmapWidth: Int, bitmapHeight: Int,
        targetCellPx: Float, baseTravelPx: Float, gravityPx: Float,
    ): List<BorderShard> {
        if (!layout.isReady || !layout.hasBorder || bitmapWidth <= 0 || bitmapHeight <= 0) return emptyList()
        val cell = targetCellPx.coerceAtLeast(18f)
        val shards = ArrayList<BorderShard>(40)
        for (strip in partitionBorderStrips(layout)) {
            val horiz = strip.edge == BorderEdge.TOP || strip.edge == BorderEdge.BOTTOM
            val major = if (horiz) strip.rect.width else strip.rect.height
            val minor = if (horiz) strip.rect.height else strip.rect.width
            val rows = if (minor >= cell * 0.7f) 2 else 1
            val cols = (major / cell).roundToInt().coerceIn(if (major < cell * 0.6f) 1 else 2, if (rows == 2) 6 else 8)
            val grid = Array(rows + 1) { r ->
                Array(cols + 1) { c ->
                    val u = ((c.toFloat() / cols) + if (c in 1 until cols) (hash(strip.edge.ordinal, r, c, 11) * 2f - 1f) * 0.15f / cols else 0f).coerceIn(0f, 1f)
                    val v = ((r.toFloat() / rows) + if (r in 1 until rows) (hash(strip.edge.ordinal, r, c, 29) * 2f - 1f) * 0.16f / rows else 0f).coerceIn(0f, 1f)
                    if (horiz) Offset(strip.rect.left + u * strip.rect.width, strip.rect.top + v * strip.rect.height)
                    else Offset(strip.rect.left + v * strip.rect.width, strip.rect.top + u * strip.rect.height)
                }
            }
            for (r in 0 until rows) {
                val outer = if (strip.edge == BorderEdge.TOP || strip.edge == BorderEdge.LEFT) r == 0 else r == rows - 1
                for (c in 0 until cols) {
                    val p00 = grid[r][c]
                    val p10 = grid[r][c + 1]
                    val p11 = grid[r + 1][c + 1]
                    val p01 = grid[r + 1][c]
                    val diag = ((r + c + strip.edge.ordinal) and 1) == 0
                    val seed = strip.edge.ordinal * 997 + r * 71 + c * 13
                    shards += makeShard(strip.edge, if (diag) listOf(p00, p10, p11) else listOf(p00, p10, p01), layout, bitmapWidth, bitmapHeight, baseTravelPx, gravityPx, outer, seed)
                    shards += makeShard(strip.edge, if (diag) listOf(p00, p11, p01) else listOf(p10, p11, p01), layout, bitmapWidth, bitmapHeight, baseTravelPx, gravityPx, outer, seed + 5)
                }
            }
        }
        return shards
    }

    private fun makeShard(
        edge: BorderEdge, verts: List<Offset>, layout: CropBorderStageLayout,
        bw: Int, bh: Int, baseTravelPx: Float, gravityPx: Float, isOuter: Boolean, seed: Int,
    ): BorderShard {
        val img = layout.imageRect
        val pivot = Offset((verts[0].x + verts[1].x + verts[2].x) / 3f, (verts[0].y + verts[1].y + verts[2].y) / 3f)
        val bx0 = floor(((verts.minOf { it.x } - img.left) / img.width) * bw).toInt().coerceIn(0, bw - 1)
        val by0 = floor(((verts.minOf { it.y } - img.top) / img.height) * bh).toInt().coerceIn(0, bh - 1)
        val bx1 = ceil(((verts.maxOf { it.x } - img.left) / img.width) * bw).toInt().coerceIn(bx0 + 1, bw)
        val by1 = ceil(((verts.maxOf { it.y } - img.top) / img.height) * bh).toInt().coerceIn(by0 + 1, bh)
        val dst = Rect(
            img.left + (bx0.toFloat() / bw) * img.width, img.top + (by0.toFloat() / bh) * img.height,
            img.left + (bx1.toFloat() / bw) * img.width, img.top + (by1.toFloat() / bh) * img.height,
        )
        val normal = when (edge) {
            BorderEdge.TOP -> Offset(0f, -1f)
            BorderEdge.BOTTOM -> Offset(0f, 1f)
            BorderEdge.LEFT -> Offset(-1f, 0f)
            BorderEdge.RIGHT -> Offset(1f, 0f)
        }
        val center = layout.cropRect.center
        val rx = pivot.x - center.x
        val ry = pivot.y - center.y
        val rLen = hypot(rx.toDouble(), ry.toDouble()).toFloat().coerceAtLeast(1e-4f)
        val dirX = normal.x * 0.74f + (rx / rLen) * 0.26f
        val dirY = normal.y * 0.74f + (ry / rLen) * 0.26f
        val dLen = hypot(dirX.toDouble(), dirY.toDouble()).toFloat().coerceAtLeast(1e-4f)
        val travel = baseTravelPx * (if (isOuter) 1.18f else 0.92f) * (0.82f + 0.36f * hash(seed, 3))
        val shifted = (atan2(ry.toDouble(), rx.toDouble()) + 3.0 * PI / 4.0) % (2.0 * PI)
        val angle = ((if (shifted < 0.0) shifted + 2.0 * PI else shifted) / (2.0 * PI)).toFloat().coerceIn(0f, 1f)
        val delay = (angle * 0.14f + (if (isOuter) 0f else 0.035f) + hash(seed, 7) * 0.045f).coerceIn(0f, 0.22f)
        val spin = (if (pivot.x >= center.x) 1f else -1f) * (8f + 16f * hash(seed, 17)) * if (hash(seed, 23) > 0.25f) 1f else -0.65f
        return BorderShard(
            edge, verts, pivot, IntRect(bx0, by0, bx1, by1), dst,
            Offset((dirX / dLen) * travel, (dirY / dLen) * travel),
            gravityPx * (0.75f + 0.5f * hash(seed, 31)), spin, delay,
            SHARD_ACCENTS[(angle * SHARD_ACCENTS.size).toInt().coerceIn(0, SHARD_ACCENTS.lastIndex)],
        )
    }

    fun evaluateShard(shard: BorderShard, breakProgress: Float): ShardState {
        val p = breakProgress.coerceIn(0f, 1f)
        if (p <= 0f) return ShardState(0f, 0f, 0f, 1f, 1f, 0f)
        val local = ((p - shard.delay) / (1f - shard.delay).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
        val ease = 1f - (1f - local).pow(3)
        val alpha = if (local <= 0.14f) 1f else {
            val f = ((local - 0.14f) / 0.86f).coerceIn(0f, 1f)
            (1f - f * f * (3f - 2f * f)).coerceIn(0f, 1f)
        }
        val rim = when {
            local <= 0.01f || local >= 0.52f -> 0f
            local < 0.12f -> ((local - 0.01f) / 0.11f) * 0.48f
            else -> (1f - (local - 0.12f) / 0.40f) * 0.48f
        }.coerceIn(0f, 0.48f)
        return ShardState(
            shard.velocity.x * ease, shard.velocity.y * ease + shard.gravity * local * local,
            shard.rotationDeg * ease, 1f - 0.18f * local, alpha, rim,
        )
    }

    private fun hash(a: Int, b: Int, c: Int = 0, d: Int = 0): Float {
        var h = a * 374761393 + b * 668265263 + c * 2147483647 + d * 1274126177
        h = (h xor (h ushr 13)) * 1274126177
        h = h xor (h ushr 16)
        return (h and 0x7FFFFFFF).toFloat() / 0x7FFFFFFF.toFloat()
    }
}

private class CachedShard(val shard: BorderShard, val path: Path, val src: AndroidRect, val dst: RectF)

private class CropStageRenderer(
    private val density: Float,
    private val layout: CropBorderStageLayout,
    bitmapWidth: Int,
    bitmapHeight: Int,
) {
    private val sparkR = 15f * density
    private val cropPath = Path().apply {
        val c = layout.cropRect
        moveTo(c.left, c.top)
        lineTo(c.right, c.top)
        lineTo(c.right, c.bottom)
        lineTo(c.left, c.bottom)
        close()
    }
    private val measure = PathMeasure(cropPath, false)
    private val perimeter = measure.length
    private val sweep = SweepGradient(layout.cropRect.center.x, layout.cropRect.center.y, CropBorderGeometry.TRACE_COLORS, CropBorderGeometry.TRACE_STOPS)
    private val sparkShader = RadialGradient(
        0f, 0f, sparkR,
        intArrayOf(0xFFFFFFFF.toInt(), 0xD8FFFFFF.toInt(), 0x668AB4F8.toInt(), 0x004285F4),
        floatArrayOf(0f, 0.28f, 0.62f, 1f), Shader.TileMode.CLAMP,
    )
    private val shards = CropBorderGeometry.generateShards(
        layout, bitmapWidth, bitmapHeight, 46f * density, 42f * density, 12f * density,
    ).map { s ->
        val p = Path().apply {
            moveTo(s.vertices[0].x, s.vertices[0].y)
            lineTo(s.vertices[1].x, s.vertices[1].y)
            lineTo(s.vertices[2].x, s.vertices[2].y)
            close()
        }
        CachedShard(s, p, AndroidRect(s.srcRect.left, s.srcRect.top, s.srcRect.right, s.srcRect.bottom), RectF(s.dstRect.left, s.dstRect.top, s.dstRect.right, s.dstRect.bottom))
    }

    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tracePath = Path()
    private val tailPath = Path()
    private val matrix = Matrix()
    private val tipPos = FloatArray(2)
    private val imgDst = RectF(layout.imageRect.left, layout.imageRect.top, layout.imageRect.right, layout.imageRect.bottom)
    private val cropDst = RectF(layout.cropRect.left, layout.cropRect.top, layout.cropRect.right, layout.cropRect.bottom)
    private val frameRect = RectF()

    fun draw(nc: AndroidCanvas, bitmap: Bitmap, playhead: Float, isDark: Boolean, outlineArgb: Int) {
        val phase = CropBorderTimeline.evaluate(playhead, layout.hasBorder)
        val rootSave = nc.save()
        try {
            if (phase.entryScale != 1f) nc.scale(phase.entryScale, phase.entryScale, layout.imageRect.center.x, layout.imageRect.center.y)
            if (!phase.isBreaking || !layout.hasBorder) {
                bmpPaint.alpha = 255
                nc.drawBitmap(bitmap, null, imgDst, bmpPaint)
                drawHairline(nc, imgDst, outlineArgb)
            } else {
                val cropSave = nc.save()
                try {
                    nc.clipRect(cropDst)
                    bmpPaint.alpha = 255
                    nc.drawBitmap(bitmap, null, imgDst, bmpPaint)
                } finally {
                    nc.restoreToCount(cropSave)
                }
                drawHairline(nc, cropDst, outlineArgb)
                if (phase.breakProgress < 1f) drawShards(nc, bitmap, phase.breakProgress)
            }
            if (phase.traceAlpha > 0.005f && phase.traceProgress > 0f && perimeter > 0f) drawTrace(nc, phase, isDark)
        } finally {
            nc.restoreToCount(rootSave)
        }
    }

    private fun drawShards(nc: AndroidCanvas, bitmap: Bitmap, breakProgress: Float) {
        for (item in shards) {
            val st = CropBorderGeometry.evaluateShard(item.shard, breakProgress)
            if (st.alpha <= 0.005f) continue
            val p = item.shard.pivot
            val save = nc.save()
            try {
                nc.translate(st.dx, st.dy)
                nc.rotate(st.rotationDeg, p.x, p.y)
                nc.scale(st.scale, st.scale, p.x, p.y)
                val clipSave = nc.save()
                try {
                    nc.clipPath(item.path)
                    bmpPaint.alpha = (st.alpha * 255f).roundToInt().coerceIn(0, 255)
                    nc.drawBitmap(bitmap, item.src, item.dst, bmpPaint)
                } finally {
                    nc.restoreToCount(clipSave)
                }
                if (st.rimAlpha > 0.01f) {
                    strokePaint.shader = null
                    strokePaint.color = scaleAlpha(item.shard.accentArgb, st.rimAlpha * st.alpha)
                    strokePaint.strokeWidth = 0.85f * density
                    nc.drawPath(item.path, strokePaint)
                }
            } finally {
                nc.restoreToCount(save)
            }
        }
    }

    private fun drawTrace(nc: AndroidCanvas, phase: CropBorderPhase, isDark: Boolean) {
        val scale = (minOf(layout.cropRect.width, layout.cropRect.height) / (48f * density)).coerceIn(0.45f, 1f)
        val boost = 1f + 0.35f * phase.flash
        matrix.setRotate(-135f + 58f * phase.traceProgress + 24f * phase.breakProgress, layout.cropRect.center.x, layout.cropRect.center.y)
        sweep.setLocalMatrix(matrix)

        val endDist = perimeter * phase.traceProgress
        tracePath.rewind()
        measure.getSegment(0f, endDist, tracePath, true)

        drawStroke(nc, tracePath, 13f * density * scale * boost, phase.traceAlpha * if (isDark) 0.24f else 0.16f, sweep)
        drawStroke(nc, tracePath, 6.5f * density * scale * boost, phase.traceAlpha * 0.44f, sweep)
        drawStroke(nc, tracePath, 2.8f * density * scale, phase.traceAlpha * 0.96f, sweep)
        drawStroke(nc, tracePath, 1.15f * density * scale, phase.traceAlpha * (0.72f + 0.28f * phase.flash), null)

        if (phase.traceProgress < 0.999f) {
            tailPath.rewind()
            measure.getSegment(perimeter * (phase.traceProgress - 0.22f).coerceAtLeast(0f), endDist, tailPath, true)
            drawStroke(nc, tailPath, 4f * density * scale, phase.traceAlpha * 0.34f, null)
            measure.getPosTan(endDist, tipPos, null)
            drawSpark(nc, tipPos[0], tipPos[1], sparkR * scale, 2.4f * density * scale, phase.traceAlpha * (phase.traceProgress / 0.06f).coerceIn(0f, 1f))
        }
        if (phase.flash > 0.01f) {
            drawSpark(nc, layout.cropRect.left, layout.cropRect.top, sparkR * scale * (1.15f + 0.35f * phase.flash), 2.75f * density * scale, phase.flash * 0.92f)
        }
    }

    private fun drawStroke(nc: AndroidCanvas, path: Path, width: Float, alpha: Float, shader: Shader?) {
        strokePaint.shader = shader
        if (shader == null) strokePaint.color = AndroidColor.WHITE
        strokePaint.strokeWidth = width
        strokePaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawPath(path, strokePaint)
    }

    private fun drawHairline(nc: AndroidCanvas, target: RectF, argb: Int) {
        val width = 1f * density
        val half = width * 0.5f
        frameRect.set(target.left - half, target.top - half, target.right + half, target.bottom + half)
        strokePaint.shader = null
        strokePaint.color = argb
        strokePaint.strokeWidth = width
        nc.drawRect(frameRect, strokePaint)
    }

    private fun drawSpark(nc: AndroidCanvas, x: Float, y: Float, radius: Float, coreR: Float, alpha: Float) {
        if (alpha <= 0.01f || radius <= 0f) return
        val s = radius / sparkR
        matrix.setScale(s, s)
        matrix.postTranslate(x, y)
        sparkShader.setLocalMatrix(matrix)
        sparkPaint.shader = sparkShader
        sparkPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(x, y, radius, sparkPaint)
        sparkPaint.shader = null
        sparkPaint.color = AndroidColor.WHITE
        sparkPaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(x, y, coreR, sparkPaint)
    }

    private fun scaleAlpha(argb: Int, factor: Float): Int =
        (((argb ushr 24) * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255) shl 24) or (argb and 0x00FFFFFF)
}

// Save only the playhead. The ViewModel retains the same preview bitmap across rotation.
private val CropPlayheadSaver = Saver<Animatable<Float, AnimationVector1D>, Float>(
    save = { it.value },
    restore = { Animatable(it) },
)

@Composable
internal fun CropBorderAnimation(
    preview: CropBorderPreview?,
    progress: ProcessingProgress,
    onFinished: () -> Unit,
    onCancel: () -> Unit,
) {
    val currentOnFinished by rememberUpdatedState(onFinished)
    val playhead = key(preview?.bitmap) {
        rememberSaveable(saver = CropPlayheadSaver) { Animatable(0f) }
    }
    val finished by remember(playhead) { derivedStateOf { playhead.value >= 1f } }
    LaunchedEffect(preview) {
        if (preview == null) return@LaunchedEffect
        val hasBorder = CropBorderGeometry.hasRemovableBorder(preview.sourceWidth, preview.sourceHeight, preview.bounds)
        val remainingMs = ((1f - playhead.value) * CropBorderTimeline.durationMillis(hasBorder)).roundToInt()
        if (remainingMs > 0) {
            playhead.animateTo(1f, tween(remainingMs, easing = LinearEasing))
        } else {
            playhead.snapTo(1f)
        }
        currentOnFinished()
    }

    val density = LocalDensity.current.density
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val outlineArgb = remember(isDark) { if (isDark) Color.White.copy(alpha = 0.16f).toArgb() else Color.Black.copy(alpha = 0.11f).toArgb() }
    val description = stringResource(R.string.feature_crop_black_border)
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    val renderer = remember(preview, canvasSize, density) {
        val active = preview ?: return@remember null
        val layout = CropBorderGeometry.computeLayout(
            active.sourceWidth, active.sourceHeight, active.bounds,
            canvasSize.width.toFloat(), canvasSize.height.toFloat(), 24f * density,
        )
        if (layout.isReady) CropStageRenderer(density, layout, active.bitmap.width, active.bitmap.height) else null
    }

    val jobActive = progress.isIndeterminate || progress.completed < progress.total
    val showFullProgress = preview == null || (finished && jobActive)
    val showBatchCount = preview != null && !finished && progress.total > 1 && jobActive

    Surface(
        modifier = Modifier.fillMaxSize().testTag("crop-animation-screen"),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (preview != null) {
                    Canvas(
                        Modifier.fillMaxSize().onSizeChanged { canvasSize = it }
                            .semantics { contentDescription = description }
                            .testTag("crop-animation-canvas"),
                    ) {
                        val activeRenderer = renderer ?: return@Canvas
                        drawIntoCanvas { activeRenderer.draw(it.nativeCanvas, preview.bitmap, playhead.value, isDark, outlineArgb) }
                    }
                } else {
                    CircularProgressIndicator(Modifier.size(34.dp).testTag("crop-animation-loading"), strokeWidth = 3.dp)
                }
            }
            CropBorderFooter(progress, showFullProgress, showBatchCount, onCancel)
        }
    }
}

@Composable
private fun CropBorderFooter(
    progress: ProcessingProgress,
    showFullProgress: Boolean,
    showBatchCount: Boolean,
    onCancel: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val countLabel = remember(locale, progress.completed, progress.total) {
        if (progress.total > 1) {
            val fmt = NumberFormat.getIntegerInstance(locale)
            "${fmt.format(progress.completed.coerceIn(0, progress.total))}/${fmt.format(progress.total)}"
        } else null
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showFullProgress) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = progress.message.asString().ifBlank { stringResource(R.string.main_processing) },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!progress.isIndeterminate) {
                        Text(countLabel ?: NumberFormat.getPercentInstance(locale).format(progress.fraction), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (progress.isIndeterminate) LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
                else LinearProgressIndicator(progress = { progress.fraction }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape))
            }
        } else {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (showBatchCount && countLabel != null) {
                    Text(countLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        TextButton(onClick = onCancel, modifier = Modifier.testTag("crop-animation-cancel")) {
            Text(stringResource(R.string.main_cancel))
        }
    }
}
