package com.poppinzhang.natsuko.ui

import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.roundToInt

/** The traveling highlight used for both crop boundaries and split guides. */
internal class IridescentTrace(
    path: Path,
    private val density: Float,
    referenceSize: Float,
    private val shader: Shader,
) {
    private val measure = PathMeasure(path, false)
    private val length = measure.length
    private val start = FloatArray(2).also { measure.getPosTan(0f, it, null) }
    private val scale = (referenceSize / (48f * density)).coerceIn(0.45f, 1f)
    private val sparkR = 15f * density
    private val sparkShader = RadialGradient(
        0f, 0f, sparkR,
        intArrayOf(0xFFFFFFFF.toInt(), 0xD8FFFFFF.toInt(), 0x668AB4F8.toInt(), 0x004285F4),
        floatArrayOf(0f, 0.28f, 0.62f, 1f), Shader.TileMode.CLAMP,
    )
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tracePath = Path()
    private val tailPath = Path()
    private val matrix = Matrix()
    private val tipPos = FloatArray(2)

    fun draw(
        nc: AndroidCanvas, progress: Float, alpha: Float, flash: Float, isDark: Boolean, shaderMatrix: Matrix,
    ) {
        if (alpha <= 0.005f || progress <= 0f || length <= 0f) return
        val boost = 1f + 0.35f * flash
        shader.setLocalMatrix(shaderMatrix)
        val endDist = length * progress
        tracePath.rewind()
        measure.getSegment(0f, endDist, tracePath, true)

        drawStroke(nc, tracePath, 13f * density * scale * boost, alpha * if (isDark) 0.24f else 0.16f, shader)
        drawStroke(nc, tracePath, 6.5f * density * scale * boost, alpha * 0.44f, shader)
        drawStroke(nc, tracePath, 2.8f * density * scale, alpha * 0.96f, shader)
        drawStroke(nc, tracePath, 1.15f * density * scale, alpha * (0.72f + 0.28f * flash), null)

        if (progress < 0.999f) {
            tailPath.rewind()
            measure.getSegment(length * (progress - 0.22f).coerceAtLeast(0f), endDist, tailPath, true)
            drawStroke(nc, tailPath, 4f * density * scale, alpha * 0.34f, null)
            measure.getPosTan(endDist, tipPos, null)
            drawSpark(nc, tipPos[0], tipPos[1], sparkR * scale, 2.4f * density * scale, alpha * (progress / 0.06f).coerceIn(0f, 1f))
        }
        if (flash > 0.01f) {
            drawSpark(nc, start[0], start[1], sparkR * scale * (1.15f + 0.35f * flash), 2.75f * density * scale, flash * 0.92f)
        }
    }

    private fun drawStroke(nc: AndroidCanvas, path: Path, width: Float, alpha: Float, shader: Shader?) {
        strokePaint.shader = shader
        if (shader == null) strokePaint.color = AndroidColor.WHITE
        strokePaint.strokeWidth = width
        strokePaint.alpha = (alpha * 255f).roundToInt().coerceIn(0, 255)
        nc.drawPath(path, strokePaint)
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

    companion object {
        private val TRACE_COLORS = intArrayOf(
            0xFF4285F4.toInt(), 0xFF2DA8FF.toInt(), 0xFF34A853.toInt(),
            0xFFFBBC05.toInt(), 0xFFEA4335.toInt(), 0xFF8AB4F8.toInt(), 0xFF4285F4.toInt(),
        )
        private val TRACE_STOPS = floatArrayOf(0f, 0.17f, 0.35f, 0.55f, 0.75f, 0.90f, 1f)

        fun sweep(x: Float, y: Float): Shader = SweepGradient(x, y, TRACE_COLORS, TRACE_STOPS)

        fun linear(x: Float, y: Float): Shader =
            LinearGradient(0f, 0f, x, y, TRACE_COLORS, TRACE_STOPS, Shader.TileMode.REPEAT)
    }
}
