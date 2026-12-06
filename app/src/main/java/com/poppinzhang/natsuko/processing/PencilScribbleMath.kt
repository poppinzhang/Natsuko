package com.poppinzhang.natsuko.processing

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.sin

/** Grain and stroke geometry in source pixels, relative to the center of the redaction. */
internal object PencilScribbleMath {
    const val BACKGROUND_ARGB = 0xFFF2ECE0.toInt()
    const val TILE_SIZE = 96

    fun hashFloat(a: Int, b: Int, c: Int = 0): Float {
        var x = 0x517CC1B7 xor (a * 0x27D4EB2D) xor (b * 0x165667B1) xor (c * 0x9E3779B9.toInt())
        x = (x xor (x ushr 15)) * 0x85EBCA6B.toInt()
        x = (x xor (x ushr 13)) * 0xC2B2AE35.toInt()
        x = x xor (x ushr 16)
        return (x ushr 8) * (1f / 16777216f)
    }

    fun hashSigned(a: Int, b: Int, c: Int = 0) = hashFloat(a, b, c) * 2f - 1f

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lerp(start: Float, end: Float, t: Float) = start + (end - start) * t

    fun periodicNoise(u: Int, v: Int, cellW: Int, cellH: Int, seed: Int): Float {
        val x = Math.floorMod(u, TILE_SIZE)
        val y = Math.floorMod(v, TILE_SIZE)
        val left = x / cellW
        val top = y / cellH
        val right = (left + 1) % (TILE_SIZE / cellW)
        val bottom = (top + 1) % (TILE_SIZE / cellH)
        val tx = smoothstep(0f, cellW.toFloat(), (x % cellW).toFloat())
        val ty = smoothstep(0f, cellH.toFloat(), (y % cellH).toFloat())
        return lerp(
            lerp(hashFloat(left, top, seed), hashFloat(right, top, seed), tx),
            lerp(hashFloat(left, bottom, seed), hashFloat(right, bottom, seed), tx),
            ty,
        )
    }

    private inline fun grainTile(paper: Boolean = false, pixel: (Float) -> Int): IntArray =
        IntArray(TILE_SIZE * TILE_SIZE) { index ->
            val u = index % TILE_SIZE
            val v = index / TILE_SIZE
            val macro = periodicNoise(u, v, 16, 16, 11)
            val mid = periodicNoise(u, v, 4, 4, 53)
            val tooth = periodicNoise(u, v, 2, 2, 23)
            val fine = hashFloat(u, v, 71)
            val height = if (paper) {
                (0.12f * macro + 0.30f * mid + 0.36f * tooth + 0.22f * fine - 0.20f) / 0.60f
            } else {
                val streak = periodicNoise(u, v, 6, 1, 37)
                (0.08f * macro + 0.22f * mid + 0.28f * tooth + 0.22f * streak + 0.20f * fine - 0.18f) / 0.64f
            }
            pixel(height.coerceIn(0f, 1f))
        }

    fun paperToothTile(): IntArray {
        val pixels = grainTile(paper = true) { h ->
            when {
                h < 0.18f -> ((10f + 18f * ((0.18f - h) / 0.18f)).roundToInt() shl 24) or 0xC4B8A2
                h > 0.84f -> ((12f + 18f * ((h - 0.84f) / 0.16f)).roundToInt() shl 24) or 0xFFFFFF
                else -> 0
            }
        }
        for (fiber in 0 until 6) {
            val x = (hashFloat(fiber, 0, 91) * TILE_SIZE).toInt()
            val y = (hashFloat(fiber, 1, 91) * TILE_SIZE).toInt()
            val dx = if (fiber % 2 == 0) 1 else -1
            val dy = if (fiber % 3 == 0) 1 else 0
            for (step in 0 until 4 + fiber % 3) {
                val row = (y + step * dy) % TILE_SIZE
                val index = row * TILE_SIZE + Math.floorMod(x + step * dx, TILE_SIZE)
                if (pixels[index] == 0) pixels[index] = 0x12B5A78E
            }
        }
        return pixels
    }

    private fun argbLerp(alpha: Int, light: Int, dark: Int, shade: Float): Int {
        fun channel(shift: Int): Int {
            val a = (light ushr shift) and 255
            val b = (dark ushr shift) and 255
            return (a + (b - a) * shade).roundToInt() shl shift
        }
        return (alpha shl 24) or channel(16) or channel(8) or channel(0)
    }

    fun graphiteSmudgeTile() = grainTile { h ->
        val coverage = smoothstep(0.10f, 0.88f, h)
        argbLerp((4f + 30f * coverage).roundToInt(), 0x787B84, 0x5C5F68, coverage)
    }

    fun graphiteMediumTile() = grainTile { h ->
        val coverage = 0.30f * smoothstep(0.14f, 0.30f, h) + 0.70f * smoothstep(0.22f, 0.87f, h)
        argbLerp((242f * coverage).roundToInt(), 0x5B5B5E, 0x303033, coverage)
    }

    fun graphiteDarkTile() = grainTile { h ->
        val coverage = 0.40f * smoothstep(0.10f, 0.29f, h) + 0.60f * smoothstep(0.20f, 0.76f, h)
        argbLerp((255f * coverage).roundToInt(), 0x47474A, 0x262629, coverage)
    }

    fun graphiteDryTile() = grainTile { h ->
        val coverage = smoothstep(0.32f, 0.87f, h)
        argbLerp((208f * coverage).roundToInt(), 0x646468, 0x414144, coverage)
    }

    class PencilMetrics {
        var strokeWidth = 0f
        var primaryLegsRaw = 0f
        var secondaryLegsRaw = 0f
        var heavyLegsRaw = 0f
        var smudgeLegsRaw = 0f
        var strayCountRaw = 0f
    }

    fun metrics(width: Float, height: Float, out: PencilMetrics = PencilMetrics()): PencilMetrics {
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)
        val shortSide = minOf(w, h)
        val rawStroke = (0.19f * sqrt(shortSide) + 0.0018f * shortSide).coerceIn(0.65f, 11f)
        val base = minOf(rawStroke, shortSide * 0.24f).coerceAtLeast(0.5f)
        val rawLegs = h * 0.86f / (2.55f * base)
        val primary = rawLegs.coerceIn(4f, 42f)
        val density = (rawLegs / primary).coerceIn(1f, 2f)
        out.strokeWidth = (base * sqrt(density)).coerceAtMost(w * 0.12f).coerceAtLeast(0.5f)
        out.primaryLegsRaw = primary
        out.secondaryLegsRaw = (primary * 0.84f).coerceIn(3.2f, 34f)
        out.heavyLegsRaw = (primary * 0.56f).coerceIn(2.5f, 22f)
        out.smudgeLegsRaw = (primary * 0.36f).coerceIn(2f, 10f)
        out.strayCountRaw = (4f + 1.15f * sqrt(primary)).coerceIn(5f, 12f)
        return out
    }

    enum class Sweep(val id: Int, val top: Float, val bottom: Float, val slant: Float, val penLiftRate: Float) {
        SMUDGE(0, -0.27f, 0.27f, -0.02f, 0f),
        PRIMARY(1, -0.43f, 0.43f, -0.045f, 0f),
        SECONDARY(2, -0.41f, 0.44f, 0.038f, 0.22f),
        HEAVY(3, -0.29f, 0.30f, -0.025f, 0.24f);

        fun legs(metrics: PencilMetrics) = when (this) {
            SMUDGE -> metrics.smudgeLegsRaw
            PRIMARY -> metrics.primaryLegsRaw
            SECONDARY -> metrics.secondaryLegsRaw
            HEAVY -> metrics.heavyLegsRaw
        }

        fun width(stroke: Float, height: Float) = when (this) {
            SMUDGE -> minOf(1.9f * stroke, height * 0.16f)
            PRIMARY -> stroke
            SECONDARY -> 0.84f * stroke
            HEAVY -> 1.12f * stroke
        }
    }

    class Point(var x: Float = 0f, var y: Float = 0f) {
        fun set(x: Float, y: Float) {
            this.x = x
            this.y = y
        }
    }

    class SweepLeg {
        val start = Point()
        val first = Point()
        val second = Point()
        val end = Point()
        var hookDx = 0f
        var hookDy = 0f
        var connected = false
        var yLimit = 0f
        var width = 0f
        var alpha = 0f

        /** Optional closed hook at the vertex, then three cubics with mirrored interior tangents. */
        inline fun forEachCubic(emit: (Float, Float, Float, Float, Float, Float) -> Unit) {
            if (hookDx != 0f) emit(start.x + hookDx, start.y - hookDy, start.x + hookDx, start.y + hookDy, start.x, start.y)
            val dx1 = (second.x - start.x) * 0.16f
            val room1 = (yLimit - abs(first.y)).coerceAtLeast(0f)
            val dy1 = ((second.y - start.y) * 0.16f).coerceIn(-room1, room1)
            val dx2 = (end.x - first.x) * 0.16f
            val room2 = (yLimit - abs(second.y)).coerceAtLeast(0f)
            val dy2 = ((end.y - first.y) * 0.16f).coerceIn(-room2, room2)
            emit(start.x + (first.x - start.x) * 0.35f, start.y + (first.y - start.y) * 0.35f,
                first.x - dx1, first.y - dy1, first.x, first.y)
            emit(first.x + dx1, first.y + dy1, second.x - dx2, second.y - dy2, second.x, second.y)
            emit(second.x + dx2, second.y + dy2,
                end.x - (end.x - second.x) * 0.35f, end.y - (end.y - second.y) * 0.35f, end.x, end.y)
        }
    }

    fun legFade(index: Int, legsRaw: Float) = smoothstep(0f, 1f, legsRaw - index)

    /** Adjacent strokes share a turnaround vertex. Only a lifted pencil gets a fresh start. */
    inline fun buildSweepLegs(w: Float, h: Float, metrics: PencilMetrics, pass: Sweep, leg: SweepLeg,
                              draw: (index: Int, leg: SweepLeg) -> Unit) {
        val legsRaw = pass.legs(metrics)
        val nominalPitch = (pass.bottom - pass.top) * h / legsRaw
        // A continuous zigzag has limited vertical travel on a very narrow strip. Center that
        // attainable span so a width change cannot accumulate down a long chain of capped legs.
        val rowPitch = if (pass.penLiftRate == 0f) minOf(nominalPitch, 0.26f * w) else nominalPitch
        val layerWidth = pass.width(metrics.strokeWidth, h)
        val reachLimit = if (pass == Sweep.SMUDGE) w * 0.36f else w * 0.5f
        val yLimit = if (pass == Sweep.SMUDGE) h * 0.32f else h * 0.48f
        for (i in 0 until ceil(legsRaw).toInt()) {
            leg.connected = i > 0 && hashFloat(pass.id, i, 13) >= pass.penLiftRate
            if (leg.connected) {
                leg.start.set(leg.end.x, leg.end.y)
            } else {
                setVertex(w, h, pass, i, legsRaw, rowPitch, lifted = i > 0, leg.start)
            }
            setVertex(w, h, pass, i + 1, legsRaw, rowPitch, lifted = false, leg.end)
            val riseLimit = minOf(abs(leg.end.x - leg.start.x) * 0.42f, h * 0.18f)
            leg.end.y = leg.end.y.coerceIn(leg.start.y - riseLimit, leg.start.y + riseLimit)

            val hooked = leg.connected && hashFloat(pass.id, i, 10) < 0.35f
            val overshoot = minOf(w * 0.025f, rowPitch * 0.45f, reachLimit - abs(leg.start.x))
            leg.hookDx = if (!hooked) 0f else if (leg.start.x < 0f) -overshoot else overshoot
            leg.hookDy = if (hooked) minOf(rowPitch * 0.15f, yLimit - abs(leg.start.y), overshoot * 0.45f) else 0f
            setWaypoints(pass.id, i, minOf(rowPitch, h * 0.10f, abs(leg.end.x - leg.start.x) * 0.2f), yLimit, leg)
            leg.width = layerWidth * (0.76f + 0.46f * hashFloat(pass.id, i, 14))
            leg.alpha = (0.72f + 0.28f * hashFloat(pass.id, i, 15)) * legFade(i, legsRaw)
            draw(i, leg)
        }
    }

    private fun raggedReach(pass: Int, k: Int, channel: Int, margin: Float): Float {
        val base = 0.34f + 0.13f * hashFloat(pass, k, channel) + margin
        val mood = hashFloat(pass, k, channel + 1)
        return (when {
            mood < 0.28f -> base - 0.08f - 0.04f * hashFloat(pass, k, channel + 2)
            mood > 0.82f -> base + 0.035f
            else -> base
        }).coerceIn(0.22f, 0.49f)
    }

    private fun setVertex(w: Float, h: Float, pass: Sweep, k: Int, legsRaw: Float, pitch: Float,
                          lifted: Boolean, point: Point) {
        val channel = if (lifted) 40 else 20
        val left = ((k and 1) == 0) xor (pass == Sweep.SECONDARY)
        val margin = (1f - (w / h).coerceAtMost(1f)) * 0.025f
        val reach = raggedReach(pass.id, k, channel, margin) * if (pass == Sweep.SMUDGE) 0.68f else 1f
        val x = (if (left) -reach else reach) * w
        val u = (k / legsRaw).coerceIn(0f, 1f)
        val scrub = when (pass) {
            Sweep.PRIMARY -> if (k % 5 == 3) 0.38f else 0f
            Sweep.SECONDARY -> if (k % 4 == 2) 0.55f else 0f
            Sweep.HEAVY -> if (k % 3 == 2) 0.75f else 0f
            Sweep.SMUDGE -> 0f
        }
        val bunch = 0.44f * sin(1.32f * k + pass.id) + 0.58f * hashSigned(pass.id, k, channel + 3) - scrub
        val tiltLimit = minOf(pitch * 1.15f, h * 0.075f)
        val tilt = (x * pass.slant).coerceIn(-tiltLimit, tiltLimit)
        val yLimit = (if (pass == Sweep.SMUDGE) 0.29f else 0.45f) * h
        val center = (pass.top + pass.bottom) * 0.5f * h
        val y = center + (u - 0.5f) * legsRaw * pitch + bunch * pitch + tilt
        point.set(x, y.coerceIn(-yLimit, yLimit))
    }

    /** Two interior waypoints give each crossing a slight wrist bow and independent tip tremor. */
    private fun setWaypoints(id: Int, i: Int, wobble: Float, yLimit: Float, leg: SweepLeg) {
        leg.yLimit = yLimit
        val t1 = 0.31f + hashSigned(id, i, 5) * 0.07f
        val t2 = 0.68f + hashSigned(id, i, 6) * 0.07f
        val bow = (hashSigned(id, i, 7) * 0.46f - 0.08f) * wobble
        fun waypoint(p: Point, t: Float, bend: Float) {
            p.set(lerp(leg.start.x, leg.end.x, t),
                (lerp(leg.start.y, leg.end.y, t) + bend).coerceIn(-yLimit, yLimit))
        }
        waypoint(leg.first, t1, bow + hashSigned(id, i, 8) * 0.30f * wobble)
        waypoint(leg.second, t2, 0.72f * bow + hashSigned(id, i, 9) * 0.30f * wobble)
    }

    // Curated vertices are fractions of the swatch width and height. Each array is one pen-down burst.
    private val swatchSmudge = floatArrayOf(-0.24f, -0.12f, 0.25f, -0.035f, -0.24f, 0.07f, 0.24f, 0.10f)
    private val swatchPrimary = floatArrayOf(-0.39f, -0.30f, 0.34f, -0.23f, -0.31f, -0.10f, 0.41f, -0.14f,
        -0.40f, 0.03f, 0.30f, 0.12f, -0.36f, 0.16f, 0.38f, 0.28f)
    private val swatchSecondary = floatArrayOf(0.36f, -0.31f, -0.41f, -0.15f, 0.32f, -0.18f, -0.28f, -0.01f)
    private val swatchSecondaryAfterLift = floatArrayOf(-0.34f, 0.18f, 0.39f, 0.05f, -0.37f, 0.29f)
    private val swatchHeavy = floatArrayOf(-0.32f, -0.16f, 0.37f, 0.015f, -0.35f, -0.06f, 0.29f, 0.13f, -0.38f, 0.15f)

    inline fun buildSwatchLegs(pass: Sweep, leg: SweepLeg, draw: (SweepLeg) -> Unit) {
        val vertices = when (pass) {
            Sweep.SMUDGE -> swatchSmudge
            Sweep.PRIMARY -> swatchPrimary
            Sweep.SECONDARY -> swatchSecondary
            Sweep.HEAVY -> swatchHeavy
        }
        swatchBurst(pass, vertices, 0, leg, draw)
        if (pass == Sweep.SECONDARY) swatchBurst(pass, swatchSecondaryAfterLift, 3, leg, draw)
    }

    private inline fun swatchBurst(pass: Sweep, vertices: FloatArray, first: Int, leg: SweepLeg, draw: (SweepLeg) -> Unit) {
        for (k in 0 until vertices.size / 2 - 1) {
            val i = first + k
            leg.start.set(vertices[2 * k], vertices[2 * k + 1])
            leg.end.set(vertices[2 * k + 2], vertices[2 * k + 3])
            leg.connected = k > 0
            val hooked = pass == Sweep.PRIMARY && i == 3
            leg.hookDx = if (hooked) 0.014f else 0f
            leg.hookDy = if (hooked) 0.009f else 0f
            setWaypoints(pass.id, i, 0.065f, if (pass == Sweep.SMUDGE) 0.15f else 0.38f, leg)
            draw(leg)
        }
    }

    class Quadratic {
        val start = Point()
        val control = Point()
        val end = Point()

        /** de Casteljau restricted to [a, b], including the exact control of the subcurve. */
        fun subcurve(a: Float, b: Float, out: Quadratic) {
            fun interpolate(t: Float, u: Float, point: Point) {
                point.set(lerp(lerp(start.x, control.x, t), lerp(control.x, end.x, t), u),
                    lerp(lerp(start.y, control.y, t), lerp(control.y, end.y, t), u))
            }
            interpolate(a, a, out.start)
            interpolate(a, b, out.control)
            interpolate(b, b, out.end)
        }
    }

    fun strayFlick(w: Float, h: Float, k: Int, stroke: Float, out: Quadratic) {
        val reach = hashFloat(4, k, 1)
        val length = w * if (k % 3 == 2) 0.22f + 0.33f * reach else 0.38f + 0.48f * reach
        val cx = hashSigned(4, k, 2) * (0.47f * w - 0.5f * length).coerceAtLeast(0f)
        val cy = hashSigned(4, k, 3) * 0.43f * h
        val dy = hashSigned(4, k, 4) * minOf(length * 0.105f, h * 0.18f)
        fun y(value: Float) = value.coerceIn(-0.46f * h, 0.46f * h)
        out.start.set(cx - 0.5f * length, y(cy - 0.5f * dy))
        out.end.set(cx + 0.5f * length, y(cy + 0.5f * dy))
        out.control.set(cx + hashSigned(4, k, 5) * 0.08f * length,
            y(cy + hashSigned(4, k, 6) * minOf(h * 0.08f, stroke * 2.5f)))
    }
}
