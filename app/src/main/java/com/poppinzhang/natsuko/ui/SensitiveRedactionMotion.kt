package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

internal enum class RedactionMotionKind { DRAW, ERASE }

internal data class RedactionStrokeDirection(val horizontalSign: Int = 1, val verticalSign: Int = 1) {
    companion object {
        val Default = RedactionStrokeDirection()

        fun fromDrag(start: Offset, end: Offset) = RedactionStrokeDirection(
            horizontalSign = if (end.x < start.x) -1 else 1,
            verticalSign = if (end.y < start.y) -1 else 1,
        )
    }
}

internal data class StrokeSample(var position: Offset = Offset.Zero, var tangent: Offset = Offset.Zero, var distance: Float = 0f)

internal class RedactionStrokePath(
    val points: List<Offset>,
    val cumulativeLengths: FloatArray,
    val totalLength: Float,
    val strokeWidth: Float,
    val passCount: Int,
) {
    init {
        require(points.isNotEmpty() && cumulativeLengths.size == points.size)
    }

    fun sampleAt(fraction: Float, out: StrokeSample = StrokeSample()): StrokeSample {
        if (points.size == 1 || totalLength <= 0f) {
            out.position = points.first()
            out.tangent = Offset(1f, 0f)
            out.distance = 0f
            return out
        }
        val distance = totalLength * fraction.coerceIn(0f, 1f)
        val end = segmentEnd(distance)
        val delta = points[end] - points[end - 1]
        val length = hypot(delta.x, delta.y)
        val tangent = if (length > 0f) delta / length else Offset(1f, 0f)
        out.position = positionOnSegment(end, distance)
        out.tangent = tangent
        out.distance = distance
        return out
    }

    inline fun forEachPrefixSegment(fraction: Float, moveTo: (Offset) -> Unit, lineTo: (Offset) -> Unit) {
        moveTo(points.first())
        val distance = totalLength * fraction.coerceIn(0f, 1f)
        if (distance <= 0f) return
        val end = segmentEnd(distance)
        for (i in 1 until end) lineTo(points[i])
        lineTo(positionOnSegment(end, distance))
    }

    private fun segmentEnd(distance: Float): Int {
        var low = 1
        var high = points.lastIndex
        while (low < high) {
            val mid = (low + high) ushr 1
            if (cumulativeLengths[mid] < distance) low = mid + 1 else high = mid
        }
        return low
    }

    private fun positionOnSegment(end: Int, distance: Float): Offset {
        if (distance >= cumulativeLengths[end]) return points[end]
        val start = end - 1
        val u = (distance - cumulativeLengths[start]) / (cumulativeLengths[end] - cumulativeLengths[start])
        return points[start] + (points[end] - points[start]) * u
    }

    fun distanceToPoint(point: Offset): Float {
        var nearest = (point - points.first()).getDistance()
        for (i in 1 until points.size) {
            val delta = points[i] - points[i - 1]
            val fromStart = point - points[i - 1]
            val lengthSquared = delta.getDistanceSquared()
            if (lengthSquared == 0f) continue
            val u = ((fromStart.x * delta.x + fromStart.y * delta.y) / lengthSquared).coerceIn(0f, 1f)
            nearest = minOf(nearest, (fromStart - delta * u).getDistance())
        }
        return nearest
    }
}

internal data class PenDrawPhase(
    var strokeProgress: Float = 0f,
    var veilAlpha: Float = 0f,
    var outlineAlpha: Float = 0f,
    var nibAlpha: Float = 0f,
    var nibLiftProgress: Float = 0f,
    var nibScale: Float = 0f,
)

internal data class EraserWipePhase(
    var scrubProgress: Float = 0f,
    var layerAlpha: Float = 0f,
    var outlineAlpha: Float = 0f,
    var eraserAlpha: Float = 0f,
    var eraserDropProgress: Float = 0f,
    var eraserLiftProgress: Float = 0f,
    var eraserScale: Float = 0f,
)

private fun easeOutQuad(u: Float): Float = 1f - (1f - u) * (1f - u)

private fun easeInOutQuad(u: Float): Float =
    if (u < 0.5f) 2f * u * u else 1f - 2f * (1f - u) * (1f - u)

private fun smoothstep(start: Float, end: Float, t: Float): Float {
    val u = ((t - start) / (end - start)).coerceIn(0f, 1f)
    return u * u * (3f - 2f * u)
}

internal object RedactionMotionTimeline {
    private const val STROKE_END = 0.86f
    private const val SCRUB_EXPONENT = 2.2f

    fun penDrawDurationMs(passCount: Int): Int = when (passCount) {
        1 -> 210
        2 -> 240
        else -> 270
    }

    fun eraserWipeDurationMs(passCount: Int): Int = when {
        passCount <= 2 -> 250
        passCount == 3 -> 270
        else -> 290
    }

    fun evaluatePenDraw(rawProgress: Float, fromDrag: Boolean, out: PenDrawPhase = PenDrawPhase()): PenDrawPhase {
        val t = rawProgress.coerceIn(0f, 1f)
        val u = (t / STROKE_END).coerceIn(0f, 1f)
        val entry = easeOutQuad((t / 0.10f).coerceIn(0f, 1f))
        val exit = ((t - 0.80f) / (1f - 0.80f)).coerceIn(0f, 1f)
        val lift = easeOutQuad(exit)
        out.strokeProgress = 1f - (1f - u).pow(3)
        out.veilAlpha = if (fromDrag) 1f - smoothstep(0f, 0.28f, t) else 0f
        out.outlineAlpha = if (fromDrag) 0.85f + 0.15f * smoothstep(0.70f, 1f, t) else smoothstep(0.62f, 1f, t)
        out.nibAlpha = entry * (1f - easeInOutQuad(exit))
        out.nibLiftProgress = lift
        out.nibScale = 0.88f + 0.12f * entry - 0.12f * lift
        return out
    }

    fun evaluateEraserWipe(rawProgress: Float, out: EraserWipePhase = EraserWipePhase()): EraserWipePhase {
        val t = rawProgress.coerceIn(0f, 1f)
        val u = (t / STROKE_END).coerceIn(0f, 1f)
        val entry = easeOutQuad((t / 0.12f).coerceIn(0f, 1f))
        val lift = easeOutQuad(((t - 0.82f) / (1f - 0.82f)).coerceIn(0f, 1f))
        out.scrubProgress = 1f - (1f - u).pow(SCRUB_EXPONENT)
        out.layerAlpha = 1f - smoothstep(0.84f, 0.94f, t)
        out.outlineAlpha = 1f - smoothstep(0f, 0.18f, t)
        out.eraserAlpha = entry * (1f - lift)
        out.eraserDropProgress = 1f - entry
        out.eraserLiftProgress = lift
        out.eraserScale = 1f - 0.12f * lift
        return out
    }

    fun inverseScrubTime(scrubFraction: Float): Float =
        STROKE_END * (1f - (1f - scrubFraction.coerceIn(0f, 1f)).pow(1f / SCRUB_EXPONENT))
}

internal data class EraserCrumbSpec(
    val spawnProgress: Float,
    val spawnTimeT: Float,
    val speedDp: Float,
    val perpScatterDp: Float,
    val gravityDp: Float,
    val lengthDp: Float,
    val thicknessDp: Float,
    val baseAngleDeg: Float,
    val spinDeg: Float,
)

internal data class EraserCrumbState(
    var position: Offset = Offset.Zero,
    var lengthPx: Float = 0f,
    var thicknessPx: Float = 0f,
    var angleDeg: Float = 0f,
    var alpha: Float = 0f,
)

internal object RedactionStrokeGeometry {
    fun penPassCount(width: Float, height: Float): Int {
        if (width < 1f || height < 1f) return 1
        val aspect = width / height
        return when {
            aspect >= 2.2f || aspect <= 0.45f -> 1
            aspect >= 1.45f || aspect < 0.68f -> 2
            else -> 3
        }
    }

    fun eraserPassCount(width: Float, height: Float): Int {
        if (width < 1f || height < 1f) return 2
        val aspect = width / height
        return when {
            aspect >= 2.2f || aspect <= 0.45f -> 2
            aspect > 1.45f || aspect < 0.68f -> 3
            else -> 4
        }
    }

    fun buildPenDrawPath(
        rect: Rect,
        direction: RedactionStrokeDirection = RedactionStrokeDirection.Default,
    ): RedactionStrokePath {
        val passes = penPassCount(rect.width, rect.height)
        val vertical = rect.height > 0f && rect.width / rect.height < 0.68f
        val w = (if (vertical) rect.height else rect.width).coerceAtLeast(0f)
        val h = (if (vertical) rect.width else rect.height).coerceAtLeast(0f)
        val band = h / passes
        val stroke = (if (passes == 1) 1.18f else 1.28f) * band + 4f
        val r = stroke * 0.5f
        // Each pass spans both edges. The farthest point in its band is at most 0.54 band away.
        val points = buildList {
            if (passes == 1) {
                add(Offset(-r, 0.46f * h))
                add(Offset(w + 0.25f * r, 0.54f * h))
            } else {
                add(Offset(-r, 0.47f * band))
                for (k in 0 until passes) {
                    val right = k % 2 == 0
                    val last = k == passes - 1
                    val overhang = (if (last) 0.25f else 0.12f) * r
                    val x = if (right) w + overhang else -overhang
                    add(Offset(x, (k + 0.53f) * band))
                    if (!last) {
                        val controlX = if (right) w + 0.22f * r else -0.22f * r
                        quadraticTurn(Offset(controlX, (k + 1f) * band), Offset(x, (k + 1.47f) * band), 6)
                    }
                }
            }
        }
        return canvasPath(rect, points, stroke, passes, vertical, direction)
    }

    fun buildEraserWipePath(rect: Rect): RedactionStrokePath {
        val passes = eraserPassCount(rect.width, rect.height)
        if (passes == 2) return stripScrub(rect)

        val w = rect.width
        val h = rect.height
        val diagonal = hypot(w, h)
        val tangent = Offset(w / diagonal, -h / diagonal)
        val bandPerp = w * h / (passes * diagonal)
        val stroke = 2.48f * bandPerp + 4f
        val r = stroke * 0.5f
        // Every point is within bandPerp of its nearest infinite slice. Its projection can
        // overrun an x-edge endpoint by at most bandPerp * h/w along the tangent (w/h for
        // a y-edge). Extending by those bounds preserves that distance on the finite passes.
        val minExtension = maxOf(0.45f * r, 0.25f * diagonal / passes)
        val xExtension = maxOf(minExtension, bandPerp * h / w)
        val yExtension = maxOf(minExtension, bandPerp * w / h)
        val points = buildList {
            for (k in 0 until passes) {
                val c = (2 * k + 1).toFloat() / passes
                val lowX = maxOf(0f, c - 1f) * w
                val highX = minOf(1f, c) * w
                var backward = if (c <= 1f) xExtension else yExtension
                val forward = if (c <= 1f) yExtension else xExtension
                if (k == 0) backward = maxOf(backward + 0.75f * r, r / tangent.x)
                val low = Offset(lowX, (c - lowX / w) * h) - tangent * backward
                val high = Offset(highX, (c - highX / w) * h) + tangent * forward
                val upRight = k % 2 == 0
                val start = if (upRight) low else high
                if (k == 0) {
                    add(start)
                } else {
                    val outward = if (upRight) -tangent else tangent
                    quadraticTurn((last() + start) * 0.5f + outward * r, start, 4)
                }
                add(if (upRight) high else low)
            }
        }
        return canvasPath(rect, points, stroke, passes)
    }

    private fun stripScrub(rect: Rect): RedactionStrokePath {
        val vertical = rect.height > rect.width
        val w = maxOf(rect.width, rect.height, 0f)
        val h = minOf(rect.width, rect.height).coerceAtLeast(0f)
        val stroke = 0.84f * h + 4f
        val r = stroke * 0.5f
        val right = w + 0.12f * r
        // At every x, the two waves cover their respective half with at most 0.33 h of reach.
        val points = buildList {
            add(Offset(-r, 0.28f * h))
            for (i in 0 until 10) {
                val u = i / 9f
                add(Offset(right * u, (0.28f + 0.05f * sin(3 * PI * u).toFloat()) * h))
            }
            quadraticTurn(Offset(right + 0.2f * r, 0.5f * h), Offset(right, 0.72f * h), 5)
            for (i in 1 until 10) {
                val u = i / 9f
                add(Offset(right * (1f - u) - 0.25f * r * u, (0.72f - 0.05f * sin(3 * PI * u).toFloat()) * h))
            }
        }
        return canvasPath(rect, points, stroke, 2, vertical)
    }

    private fun MutableList<Offset>.quadraticTurn(control: Offset, end: Offset, steps: Int) {
        val start = last()
        for (i in 1 until steps) {
            val u = i.toFloat() / steps
            val v = 1f - u
            add(start * (v * v) + control * (2f * v * u) + end * (u * u))
        }
        add(end)
    }

    private fun canvasPath(
        rect: Rect,
        local: List<Offset>,
        stroke: Float,
        passes: Int,
        vertical: Boolean = false,
        direction: RedactionStrokeDirection = RedactionStrokeDirection.Default,
    ): RedactionStrokePath {
        val points = local.map {
            val x = if (vertical) it.y else it.x
            val y = if (vertical) it.x else it.y
            Offset(
                if (direction.horizontalSign < 0) rect.right - x else rect.left + x,
                if (direction.verticalSign < 0) rect.bottom - y else rect.top + y,
            )
        }
        val lengths = FloatArray(points.size)
        for (i in 1 until points.size) lengths[i] = lengths[i - 1] + (points[i] - points[i - 1]).getDistance()
        return RedactionStrokePath(points, lengths, lengths.last(), stroke, passes)
    }

    fun computeGlyphScale(rect: Rect, density: Float): Float =
        (minOf(rect.width, rect.height) / (24f * density)).coerceIn(0.55f, 1.05f)

    fun computeNibPosition(rect: Rect, sample: StrokeSample, strokeWidth: Float, liftProgress: Float, density: Float): Offset {
        val lead = minOf(strokeWidth * 0.39f, maxOf(rect.width, rect.height) * 0.22f)
        val tip = (sample.position + sample.tangent * lead).clampedTo(rect)
        return tip + Offset(2.5f, -5f) * (density * liftProgress)
    }

    fun computeEraserPosition(
        rect: Rect, sample: StrokeSample, dropProgress: Float, liftProgress: Float, density: Float,
    ): Offset = sample.position.clampedTo(rect, outset = 3f * density) +
        Offset(-1.5f * dropProgress + 3f * liftProgress, -4f * dropProgress - 6f * liftProgress) * density

    private fun Offset.clampedTo(rect: Rect, outset: Float = 0f) = Offset(
        x.coerceIn(rect.left - outset, maxOf(rect.left - outset, rect.right + outset)),
        y.coerceIn(rect.top - outset, maxOf(rect.top - outset, rect.bottom + outset)),
    )

    fun generateEraserCrumbs(imageRect: IntRect, canvasRect: Rect, density: Float): List<EraserCrumbSpec> {
        val longest = maxOf(canvasRect.width, canvasRect.height)
        val count = when {
            longest < 10f * density -> return emptyList()
            longest < 28f * density -> 4
            minOf(canvasRect.width, canvasRect.height) >= 48f * density -> 8
            else -> 6
        }
        val topLeft = mix(mix(imageRect.left) + imageRect.top)
        val seed = mix(mix(topLeft + imageRect.right) + imageRect.bottom)
        return List(count) { i ->
            val crumb = mix(seed + i)
            fun noise(channel: Int) = (mix(crumb + channel) ushr 8) / 16777215f
            val stagger = 0.10f + 0.64f * i / (count - 1)
            val progress = (stagger + 0.05f * (noise(0) - 0.5f)).coerceIn(0.08f, 0.74f)
            EraserCrumbSpec(
                spawnProgress = progress,
                spawnTimeT = RedactionMotionTimeline.inverseScrubTime(progress),
                speedDp = 3f + 5f * noise(1),
                perpScatterDp = 7f * (noise(2) - 0.5f),
                gravityDp = 2f + 4f * noise(3),
                lengthDp = 1.6f + 1.8f * noise(4),
                thicknessDp = 0.75f + 0.65f * noise(5),
                baseAngleDeg = 180f * noise(6),
                spinDeg = 120f * (noise(7) - 0.5f),
            )
        }
    }

    // MurmurHash3's 32-bit finalizer. All overflow is intentional.
    private fun mix(value: Int): Int {
        var h = (value xor (value ushr 16)) * 0x85ebca6b.toInt()
        h = (h xor (h ushr 13)) * 0xc2b2ae35.toInt()
        return h xor (h ushr 16)
    }

    fun evaluateEraserCrumb(
        spec: EraserCrumbSpec, path: RedactionStrokePath, canvasRect: Rect, rawProgress: Float, density: Float,
        out: EraserCrumbState = EraserCrumbState(), sampleOut: StrokeSample = StrokeSample(),
    ): EraserCrumbState? {
        val lifetime = 0.26f
        if (rawProgress <= spec.spawnTimeT || rawProgress >= spec.spawnTimeT + lifetime) return null
        val age = (rawProgress - spec.spawnTimeT) / lifetime
        if (age >= 1f) return null
        val sample = path.sampleAt(spec.spawnProgress, sampleOut)
        val tangent = sample.tangent
        val perpendicular = Offset(-tangent.y, tangent.x)
        val velocity = -tangent * spec.speedDp + perpendicular * spec.perpScatterDp
        out.position = sample.position.clampedTo(canvasRect) + velocity * (density * age) +
            Offset(0f, spec.gravityDp * density * age * age)
        out.lengthPx = spec.lengthDp * density
        out.thicknessPx = spec.thicknessDp * density
        out.angleDeg = spec.baseAngleDeg + spec.spinDeg * age
        out.alpha = if (age < 0.15f) easeOutQuad(age / 0.15f) else 1f - easeOutQuad((age - 0.15f) / 0.85f)
        return out
    }
}

internal data class PendingEnter(
    val token: Long, val rect: IntRect, val direction: RedactionStrokeDirection, val fromDrag: Boolean,
    val existingIndices: Set<Int>,
)

internal data class PendingExit<StyleTag>(
    val token: Long, val removedIndex: Int, val rect: IntRect, val zSlot: Int, val wasSelected: Boolean,
    val style: StyleTag, val expectedMasks: List<IndexedValue<IntRect>>,
)

internal data class ActiveEnter(
    val id: Long, val boundIndex: Int, val rect: IntRect, val direction: RedactionStrokeDirection,
    val fromDrag: Boolean, val durationMs: Int, var startFrameNanos: Long, var progress: Float,
)

internal data class ActiveExit<StyleTag>(
    val id: Long, val rect: IntRect, val style: StyleTag, val zSlot: Int, val wasSelected: Boolean,
    val durationMs: Int, var startFrameNanos: Long, var progress: Float,
)

internal class RedactionMotionController<StyleTag> {
    companion object {
        const val MAX_CONCURRENT_EXITS = 12
        const val MIN_DRAW_PROGRESS_FOR_ERASE = 0.15f
    }

    private var nextId = 1L
    // A gesture can start a new run between the last frame and idle recomposition.
    var clockRunId = 0L
        private set
    // Increments only when active enter/exit membership changes, never on intermediate progress ticks.
    var membershipRevision = 0L
        private set
    private var pendingEnter: PendingEnter? = null
    private var pendingExit: PendingExit<StyleTag>? = null
    private val enters = mutableListOf<ActiveEnter>()
    private val exits = mutableListOf<ActiveExit<StyleTag>>()

    val activeEnters: List<ActiveEnter> get() = enters
    val activeExits: List<ActiveExit<StyleTag>> get() = exits
    val hasActiveMotions: Boolean get() = enters.isNotEmpty() || exits.isNotEmpty()
    val pendingEnterToken: Long get() = pendingEnter?.token ?: 0L
    val pendingExitToken: Long get() = pendingExit?.token ?: 0L

    fun expectAdd(
        rect: IntRect, direction: RedactionStrokeDirection, fromDrag: Boolean, animationsEnabled: Boolean,
        existingIndices: Set<Int> = emptySet(),
    ): Long {
        pendingExit = null
        pendingEnter = if (animationsEnabled) PendingEnter(nextId++, rect, direction, fromDrag, existingIndices) else null
        return pendingEnterToken
    }

    fun expectRemove(
        removedIndex: Int, rect: IntRect, zSlot: Int, wasSelected: Boolean, style: StyleTag,
        expectedMasks: List<IndexedValue<IntRect>>, animationsEnabled: Boolean,
    ): Long {
        pendingEnter = null
        pendingExit = if (animationsEnabled) {
            PendingExit(nextId++, removedIndex, rect, zSlot, wasSelected, style, expectedMasks)
        } else {
            null
        }
        return pendingExitToken
    }

    fun syncWithMasks(masks: List<IndexedValue<IntRect>>, animationsEnabled: Boolean) {
        if (!animationsEnabled) {
            clearAll()
            return
        }
        pendingExit?.let { pending ->
            if (masks == pending.expectedMasks) {
                pendingExit = null
                onMaskRemoved(pending.removedIndex, pending.rect, pending.zSlot, pending.wasSelected, pending.style, true)
            }
        }
        if (enters.removeAll { entry -> masks.none { it.index == entry.boundIndex && it.value == entry.rect } }) {
            membershipRevision++
        }
        val pending = pendingEnter ?: return
        val mask = masks.lastOrNull {
            it.value == pending.rect && it.index !in pending.existingIndices && activeEnterFor(it.index) == null
        } ?: return
        exits.removeAll { it.rect == pending.rect }
        val passes = RedactionStrokeGeometry.penPassCount(mask.value.width.toFloat(), mask.value.height.toFloat())
        if (!hasActiveMotions) clockRunId = pending.token
        enters.add(
            ActiveEnter(
                pending.token, mask.index, mask.value, pending.direction, pending.fromDrag,
                RedactionMotionTimeline.penDrawDurationMs(passes), startFrameNanos = -1L, progress = 0f,
            ),
        )
        membershipRevision++
        pendingEnter = null
    }

    fun clearPendingEnter(token: Long) {
        if (pendingEnter?.token == token) pendingEnter = null
    }

    fun clearPendingExit(token: Long) {
        if (pendingExit?.token == token) pendingExit = null
    }

    fun onMaskRemoved(
        removedIndex: Int, rect: IntRect, zSlot: Int, wasSelected: Boolean, style: StyleTag, animationsEnabled: Boolean,
    ) {
        var membershipChanged = false
        val removedEnter = activeEnterFor(removedIndex)
        if (removedEnter != null) {
            enters.remove(removedEnter)
            membershipChanged = true
        }
        for (i in enters.indices) {
            val entry = enters[i]
            if (entry.boundIndex > removedIndex) enters[i] = entry.copy(boundIndex = entry.boundIndex - 1)
        }
        // Exits already at this slot lay beneath the removed mask. Exits shifted into it lay above.
        val insertAt = exits.indexOfFirst { it.zSlot > zSlot }.let { if (it < 0) exits.size else it }
        for (i in insertAt until exits.size) exits[i] = exits[i].copy(zSlot = exits[i].zSlot - 1)
        if (!animationsEnabled || (removedEnter != null && removedEnter.progress < MIN_DRAW_PROGRESS_FOR_ERASE)) {
            if (membershipChanged) membershipRevision++
            return
        }
        val passes = RedactionStrokeGeometry.eraserPassCount(rect.width.toFloat(), rect.height.toFloat())
        if (!hasActiveMotions) clockRunId = nextId
        exits.add(
            insertAt, ActiveExit(
                nextId++, rect, style, zSlot, wasSelected, RedactionMotionTimeline.eraserWipeDurationMs(passes),
                startFrameNanos = -1L, progress = 0f,
            ),
        )
        if (exits.size > MAX_CONCURRENT_EXITS) exits.remove(exits.minBy { it.id })
        membershipRevision++
    }

    fun advanceFrame(frameNanos: Long, durationScale: Float): Boolean {
        if (durationScale <= 0f) {
            clearAll()
            return false
        }
        var membershipChanged = false
        fun progress(start: Long, durationMs: Int): Float {
            val duration = (durationMs * 1_000_000.0 * durationScale).toLong().coerceAtLeast(1L)
            return ((frameNanos - start).toDouble() / duration).toFloat().coerceIn(0f, 1f)
        }
        for (i in enters.indices.reversed()) {
            val entry = enters[i]
            val start = if (entry.startFrameNanos < 0L) frameNanos else entry.startFrameNanos
            val t = progress(start, entry.durationMs)
            entry.startFrameNanos = start
            entry.progress = t
            if (t >= 1f) {
                enters.removeAt(i)
                membershipChanged = true
            }
        }
        for (i in exits.indices.reversed()) {
            val exit = exits[i]
            val start = if (exit.startFrameNanos < 0L) frameNanos else exit.startFrameNanos
            val t = progress(start, exit.durationMs)
            exit.startFrameNanos = start
            exit.progress = t
            if (t >= 1f) {
                exits.removeAt(i)
                membershipChanged = true
            }
        }
        if (membershipChanged) membershipRevision++
        return hasActiveMotions
    }

    fun clearAll() {
        val hadActive = hasActiveMotions
        pendingEnter = null
        pendingExit = null
        enters.clear()
        exits.clear()
        if (hadActive) membershipRevision++
    }

    fun activeEnterFor(maskIndex: Int): ActiveEnter? = enters.firstOrNull { it.boundIndex == maskIndex }
}
