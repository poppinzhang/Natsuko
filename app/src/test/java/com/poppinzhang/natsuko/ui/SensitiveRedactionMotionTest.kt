package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import kotlin.math.ceil
import kotlin.math.hypot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveRedactionMotionTest {
    private val geometry = RedactionStrokeGeometry
    private val timeline = RedactionMotionTimeline
    private val directions = listOf(
        RedactionStrokeDirection(1, 1), RedactionStrokeDirection(-1, 1),
        RedactionStrokeDirection(1, -1), RedactionStrokeDirection(-1, -1),
    )
    private val rectangles = listOf(
        600 to 20, 1000 to 8, 200 to 100, 160 to 160, 100 to 200, 20 to 600, 8 to 1000, 8 to 8,
    ).map { (width, height) -> Rect(31.25f, -14.5f, 31.25f + width, -14.5f + height) }
    private val strip = IntRect(10, 20, 210, 40)
    private val square = IntRect(30, 100, 110, 180)

    @Test
    fun allPenDirectionsAndEraserCoverTheWholeRectangleWithOnePixelToSpare() {
        for (rect in rectangles) {
            for (direction in directions) assertCoverage(rect, geometry.buildPenDrawPath(rect, direction))
            assertCoverage(rect, geometry.buildEraserWipePath(rect))
        }
    }

    private fun assertCoverage(rect: Rect, path: RedactionStrokePath) {
        val nx = ceil(rect.width).toInt()
        val ny = ceil(rect.height).toInt()
        val dx = rect.width / nx
        val dy = rect.height / ny
        var worstDistance = 0f
        for (j in 0..ny) {
            for (i in 0..nx) {
                val point = Offset(rect.left + i * dx, rect.top + j * dy)
                worstDistance = maxOf(worstDistance, path.distanceToPoint(point))
            }
        }
        // Includes all corners and edges. Distance to a polyline is 1-Lipschitz, so adding
        // the distance to the nearest grid point bounds every unsampled point in every cell.
        val bound = worstDistance + hypot(dx, dy) * 0.5f
        val limit = path.strokeWidth * 0.5f - 1f
        assertTrue("Coverage bound $bound exceeds $limit for $rect and ${path.passCount} passes", bound <= limit)
    }

    @Test
    fun exactAspectBoundariesSelectTheirSpecifiedPassCountsAndDurations() {
        val cases = listOf(
            Triple(44, 1, 2), Triple(45, 1, 2), Triple(46, 2, 3),
            Triple(67, 2, 3), Triple(68, 3, 4), Triple(144, 3, 4),
            Triple(145, 2, 4), Triple(146, 2, 3), Triple(219, 2, 3), Triple(220, 1, 2),
        )
        for ((width, pen, eraser) in cases) {
            val rect = Rect(0f, 0f, width.toFloat(), 100f)
            assertEquals(pen, geometry.penPassCount(rect.width, rect.height))
            assertEquals(eraser, geometry.eraserPassCount(rect.width, rect.height))
            assertEquals(pen, geometry.buildPenDrawPath(rect).passCount)
            assertEquals(eraser, geometry.buildEraserWipePath(rect).passCount)
        }
        assertEquals(listOf(210, 240, 270), (1..3).map(timeline::penDrawDurationMs))
        assertEquals(listOf(250, 270, 290), (2..4).map(timeline::eraserWipeDurationMs))
    }

    @Test
    fun penStartsOneRadiusOutsideTheDragEdgeAndMirrorsEveryVertex() {
        assertEquals(RedactionStrokeDirection.Default, RedactionStrokeDirection.fromDrag(Offset.Zero, Offset.Zero))
        for (rect in rectangles) {
            val base = geometry.buildPenDrawPath(rect)
            for (direction in directions) {
                val end = Offset(direction.horizontalSign.toFloat(), direction.verticalSign.toFloat())
                assertEquals(direction, RedactionStrokeDirection.fromDrag(Offset.Zero, end))
                val path = geometry.buildPenDrawPath(rect, direction)
                val start = path.sampleAt(0f).position
                val outset = if (rect.width / rect.height >= 0.68f) {
                    if (direction.horizontalSign < 0) start.x - rect.right else rect.left - start.x
                } else {
                    if (direction.verticalSign < 0) start.y - rect.bottom else rect.top - start.y
                }
                assertEquals(path.strokeWidth / 2f, outset, 1e-4f)
                assertEquals(base.points.size, path.points.size)
                for ((i, p) in base.points.withIndex()) {
                    assertOffset(
                        Offset(
                            if (direction.horizontalSign < 0) rect.right - (p.x - rect.left) else p.x,
                            if (direction.verticalSign < 0) rect.bottom - (p.y - rect.top) else p.y,
                        ),
                        path.points[i],
                    )
                }
            }
        }
    }

    @Test
    fun eraserStartsWithItsCapOutsideAndTallStripsTransposeTheWidePath() {
        for (rect in rectangles) {
            val path = geometry.buildEraserWipePath(rect)
            assertTrue(path.points.size <= 40)
            val start = path.sampleAt(0f).position
            val outset = if (rect.width / rect.height <= 0.45f) rect.top - start.y else rect.left - start.x
            assertTrue("Initial cap overlaps $rect", outset >= path.strokeWidth / 2f - 1e-4f)
        }
        val wide = Rect(0f, 0f, 400f, 20f)
        val tall = Rect(0f, 0f, 20f, 400f)
        fun assertTransposed(a: RedactionStrokePath, b: RedactionStrokePath) {
            assertEquals(a.strokeWidth, b.strokeWidth, 0f)
            assertEquals(a.points.map { Offset(it.y, it.x) }, b.points)
        }
        assertTransposed(geometry.buildPenDrawPath(wide), geometry.buildPenDrawPath(tall))
        assertTransposed(geometry.buildEraserWipePath(wide), geometry.buildEraserWipePath(tall))
        assertTransposed(
            geometry.buildPenDrawPath(Rect(0f, 0f, 200f, 100f)),
            geometry.buildPenDrawPath(Rect(0f, 0f, 100f, 200f)),
        )
    }

    @Test
    fun pathSamplerAndPrefixUseArcLengthAndVisitOnlyTraversedVertices() {
        val a = Offset(10f, 20f)
        val b = Offset(13f, 20f)
        val c = Offset(13f, 24f)
        val path = RedactionStrokePath(listOf(a, b, c), floatArrayOf(0f, 3f, 7f), 7f, 5f, 1)
        fun prefix(fraction: Float): List<Offset> = buildList {
            path.forEachPrefixSegment(fraction, { add(it) }, { add(it) })
        }
        assertEquals(listOf(a), prefix(-1f))
        assertEquals(listOf(a, b), prefix(3f / 7f))
        assertEquals(listOf(a, b, Offset(13f, 22f)), prefix(5f / 7f))
        assertEquals(listOf(a, b, c), prefix(2f))
        assertEquals(StrokeSample(a, Offset(1f, 0f), 0f), path.sampleAt(-1f))
        assertEquals(StrokeSample(Offset(13f, 22f), Offset(0f, 1f), 5f), path.sampleAt(5f / 7f))
        assertEquals(StrokeSample(c, Offset(0f, 1f), 7f), path.sampleAt(2f))
        assertEquals(2f, path.distanceToPoint(Offset(15f, 22f)), 0f)
        assertEquals(5f, path.distanceToPoint(Offset(7f, 16f)), 0f)
    }

    @Test
    fun generatedPathsAreRepeatableAndThePrefixEndsAtTheGlyphSample() {
        fun check(a: RedactionStrokePath, b: RedactionStrokePath) {
            assertEquals(a.points, b.points)
            assertArrayEquals(a.cumulativeLengths, b.cumulativeLengths, 0f)
            assertEquals(a.totalLength, b.totalLength, 0f)
            assertEquals(a.strokeWidth, b.strokeWidth, 0f)
            for (step in -1..101) {
                val fraction = step / 100f
                var moves = 0
                var last = Offset.Zero
                a.forEachPrefixSegment(fraction, { moves++; last = it }, { last = it })
                val sample = a.sampleAt(fraction)
                assertEquals(1, moves)
                assertOffset(last, sample.position)
                assertEquals(1f, sample.tangent.getDistance(), 1e-5f)
                assertEquals(a.totalLength * fraction.coerceIn(0f, 1f), sample.distance, 1e-4f)
            }
        }
        for (rect in rectangles) {
            for (dir in directions) check(geometry.buildPenDrawPath(rect, dir), geometry.buildPenDrawPath(rect, dir))
            check(geometry.buildEraserWipePath(rect), geometry.buildEraserWipePath(rect))
        }
    }

    @Test
    fun zeroSubPixelAndInvertedRectanglesHaveFinitePathsSamplesAndGlyphs() {
        for (rect in listOf(
            Rect.Zero, Rect(5f, 7f, 5f, 207f), Rect(5f, 7f, 205f, 7f),
            Rect(0f, 0f, 0.4f, 0.8f), Rect(0f, 0f, 300f, 0.2f), Rect(12f, 10f, 5f, 0f),
        )) {
            val pen = geometry.buildPenDrawPath(rect)
            val eraser = geometry.buildEraserWipePath(rect)
            assertEquals(1, pen.passCount)
            assertEquals(2, eraser.passCount)
            for (path in listOf(pen, eraser)) {
                assertTrue(path.points.all { it.x.isFinite() && it.y.isFinite() })
                assertTrue(path.cumulativeLengths.all(Float::isFinite))
                assertTrue(path.strokeWidth.isFinite() && path.totalLength.isFinite())
                assertTrue(path.distanceToPoint(rect.center).isFinite())
                for (fraction in listOf(0f, 0.5f, 1f)) {
                    val sample = path.sampleAt(fraction)
                    val nib = geometry.computeNibPosition(rect, sample, path.strokeWidth, fraction, 2f)
                    val block = geometry.computeEraserPosition(rect, sample, fraction, fraction, 2f)
                    assertTrue(listOf(sample.position, sample.tangent, nib, block).all { it.x.isFinite() && it.y.isFinite() })
                }
            }
            assertTrue(geometry.computeGlyphScale(rect, 1f).isFinite())
        }
        val p = Offset(4f, 2f)
        val still = RedactionStrokePath(listOf(p, p), floatArrayOf(0f, 0f), 0f, 4f, 1)
        assertEquals(StrokeSample(p, Offset(1f, 0f), 0f), still.sampleAt(1f))
        assertEquals(0f, still.distanceToPoint(p), 0f)
        val prefix = buildList { still.forEachPrefixSegment(1f, { add(it) }, { add(it) }) }
        assertEquals(listOf(p), prefix)
    }

    @Test
    fun timelineMotionIsMonotonicAndChannelsSettleExactly() {
        var lastPen = 0f
        var lastScrub = 0f
        for (step in 0..1000) {
            val t = step / 1000f
            val pen = timeline.evaluatePenDraw(t, true)
            val eraser = timeline.evaluateEraserWipe(t)
            assertTrue(pen.strokeProgress in lastPen..1f)
            assertTrue(eraser.scrubProgress in lastScrub..1f)
            lastPen = pen.strokeProgress
            lastScrub = eraser.scrubProgress
            assertEquals(t, timeline.evaluateEraserWipe(timeline.inverseScrubTime(t)).scrubProgress, 1e-6f)
        }
        for (drag in listOf(true, false)) {
            val end = timeline.evaluatePenDraw(1f, drag)
            assertEquals(PenDrawPhase(1f, 0f, 1f, 0f, 1f, 0.88f), end)
            assertEquals(end, timeline.evaluatePenDraw(3f, drag))
            assertEquals(timeline.evaluatePenDraw(0f, drag), timeline.evaluatePenDraw(-1f, drag))
            assertEquals(1f, timeline.evaluatePenDraw(0.86f, drag).strokeProgress, 0f)
        }
        val end = timeline.evaluateEraserWipe(1f)
        assertEquals(EraserWipePhase(1f, 0f, 0f, 0f, 0f, 1f, 0.88f), end)
        assertEquals(end, timeline.evaluateEraserWipe(3f))
        assertEquals(timeline.evaluateEraserWipe(0f), timeline.evaluateEraserWipe(-1f))
        assertEquals(1f, timeline.evaluateEraserWipe(0.86f).scrubProgress, 0f)
        assertEquals(0f, timeline.inverseScrubTime(-1f), 0f)
        assertEquals(0.86f, timeline.inverseScrubTime(2f), 0f)
    }

    @Test
    fun dragVeilOutlinesAndGlyphsFollowTheirOwnTimeWindows() {
        assertEquals(PenDrawPhase(0f, 1f, 0.85f, 0f, 0f, 0.88f), timeline.evaluatePenDraw(0f, true))
        assertEquals(0.5f, timeline.evaluatePenDraw(0.14f, true).veilAlpha, 1e-5f)
        assertEquals(0f, timeline.evaluatePenDraw(0.28f, true).veilAlpha, 0f)
        assertEquals(0f, timeline.evaluatePenDraw(0f, false).veilAlpha, 0f)
        assertEquals(0f, timeline.evaluatePenDraw(0.62f, false).outlineAlpha, 0f)
        assertEquals(0.5f, timeline.evaluatePenDraw(0.81f, false).outlineAlpha, 1e-5f)
        assertEquals(0.75f, timeline.evaluatePenDraw(0.05f, false).nibAlpha, 1e-5f)
        assertEquals(0.97f, timeline.evaluatePenDraw(0.05f, false).nibScale, 1e-5f)
        assertEquals(1f, timeline.evaluatePenDraw(0.80f, false).nibAlpha, 0f)
        val lifted = timeline.evaluatePenDraw(0.90f, false)
        assertEquals(0.5f, lifted.nibAlpha, 1e-5f)
        assertEquals(0.75f, lifted.nibLiftProgress, 1e-5f)
        assertEquals(0.91f, lifted.nibScale, 1e-5f)
        assertEquals(0.875f, timeline.evaluatePenDraw(0.43f, false).strokeProgress, 1e-6f)

        assertEquals(EraserWipePhase(0f, 1f, 1f, 0f, 1f, 0f, 1f), timeline.evaluateEraserWipe(0f))
        val dropping = timeline.evaluateEraserWipe(0.06f)
        assertEquals(0.75f, dropping.eraserAlpha, 1e-5f)
        assertEquals(0.25f, dropping.eraserDropProgress, 1e-5f)
        assertEquals(0.5f, timeline.evaluateEraserWipe(0.09f).outlineAlpha, 1e-5f)
        assertEquals(0f, timeline.evaluateEraserWipe(0.18f).outlineAlpha, 0f)
        assertEquals(1f, timeline.evaluateEraserWipe(0.82f).eraserAlpha, 0f)
        assertEquals(1f, timeline.evaluateEraserWipe(0.84f).layerAlpha, 0f)
        assertEquals(0.5f, timeline.evaluateEraserWipe(0.89f).layerAlpha, 1e-5f)
        assertEquals(0f, timeline.evaluateEraserWipe(0.94f).layerAlpha, 0f)
        assertEquals(0.25f, timeline.evaluateEraserWipe(0.91f).eraserAlpha, 1e-5f)
    }

    @Test
    fun glyphsClampBeforeApplyingDensityScaledDropOrLift() {
        val rect = Rect(10f, 20f, 70f, 140f)
        assertEquals(1.05f, geometry.computeGlyphScale(rect, 1f), 0f)
        assertEquals(1f, geometry.computeGlyphScale(rect, 2.5f), 0f)
        assertEquals(0.55f, geometry.computeGlyphScale(Rect.Zero, 2f), 0f)
        val sample = StrokeSample(Offset(40f, 50f), Offset(1f, 0f), 0f)
        assertOffset(Offset(43.9f, 50f), geometry.computeNibPosition(rect, sample, 10f, 0f, 2f))
        assertOffset(Offset(66.4f, 50f), geometry.computeNibPosition(rect, sample, 1000f, 0f, 2f))
        val outside = sample.copy(position = Offset(100f, -100f))
        assertOffset(Offset(75f, 10f), geometry.computeNibPosition(rect, outside, 10f, 1f, 2f))
        assertOffset(Offset(73f, 6f), geometry.computeEraserPosition(rect, outside, 1f, 0f, 2f))
        assertOffset(Offset(82f, 2f), geometry.computeEraserPosition(rect, outside, 0f, 1f, 2f))
    }

    @Test
    fun crumbsAreSeededByImageBoundsAndExpireBeforeTheWipeFinishes() {
        fun crumbs(w: Float, h: Float) = geometry.generateEraserCrumbs(square, Rect(0f, 0f, w, h), 2f)
        assertTrue(crumbs(19f, 19f).isEmpty())
        assertEquals(4, crumbs(20f, 18f).size)
        assertEquals(4, crumbs(20f, 55f).size)
        assertEquals(6, crumbs(56f, 20f).size)
        assertEquals(6, crumbs(95f, 96f).size)
        val rect = Rect(0f, 0f, 96f, 96f)
        val path = geometry.buildEraserWipePath(rect)
        val specs = crumbs(96f, 96f)
        assertEquals(8, specs.size)
        assertEquals(specs, crumbs(96f, 96f))
        assertEquals(specs, geometry.generateEraserCrumbs(square, rect.translate(Offset(7f, 11f)), 2f))
        for (different in listOf(
            square.copy(left = 31), square.copy(top = 101), square.copy(right = 111), square.copy(bottom = 181),
        )) assertNotEquals(specs, geometry.generateEraserCrumbs(different, rect, 2f))
        assertTrue(specs.zipWithNext().all { (a, b) -> a.spawnProgress < b.spawnProgress })
        for ((i, spec) in specs.withIndex()) {
            val stagger = 0.10f + 0.64f * i / (specs.size - 1)
            assertEquals(stagger, spec.spawnProgress, 0.02501f)
            assertTrue(spec.spawnProgress in 0.08f..0.74f)
            assertEquals(spec.spawnProgress, timeline.evaluateEraserWipe(spec.spawnTimeT).scrubProgress, 1e-6f)
            val death = spec.spawnTimeT + 0.26f
            assertTrue(death < 0.66f)
            fun state(t: Float) = geometry.evaluateEraserCrumb(spec, path, rect, t, 2f)
            for (t in listOf(0f, spec.spawnTimeT, death, 1f)) assertNull(state(t))
            val mid = spec.spawnTimeT + 0.13f
            val first = requireNotNull(state(mid))
            assertEquals(first, state(mid))
            assertTrue(first.alpha > 0f && first.alpha < 1f)
            assertEquals(1f, requireNotNull(state(spec.spawnTimeT + 0.26f * 0.15f)).alpha, 1e-5f)
        }
    }

    @Test
    fun crumbFlightUsesTheClampedOriginAndTheLocalPathTangent() {
        val spec = EraserCrumbSpec(0.75f, 0.2f, 4f, 3f, 2f, 2f, 1f, 30f, -20f)
        val path = RedactionStrokePath(
            listOf(Offset(20f, 40f), Offset(20f, 80f)), floatArrayOf(0f, 40f), 40f, 10f, 1,
        )
        val state = requireNotNull(geometry.evaluateEraserCrumb(spec, path, Rect(0f, 0f, 50f, 60f), 0.33f, 2f))
        assertOffset(Offset(17f, 57f), state.position)
        assertEquals(4f, state.lengthPx, 0f)
        assertEquals(2f, state.thicknessPx, 0f)
        assertEquals(20f, state.angleDeg, 1e-5f)
    }

    @Test
    fun syncPromotesImmediatelyToTheLastUnboundMatchAndDropsStaleBindings() {
        val controller = RedactionMotionController<String>()
        val masks = listOf(IndexedValue(5, strip), IndexedValue(12, strip))
        val token = controller.expectAdd(strip, directions[2], true, true)
        assertFalse(controller.hasActiveMotions)
        assertEquals(token, controller.pendingEnterToken)
        controller.syncWithMasks(masks, true)
        assertEquals(
            ActiveEnter(token, 12, strip, directions[2], true, 210, -1L, 0f),
            controller.activeEnterFor(12),
        )
        assertTrue(controller.hasActiveMotions)
        assertEquals(0L, controller.pendingEnterToken)
        val second = controller.expectAdd(strip, directions[0], false, true)
        controller.syncWithMasks(masks, true)
        assertEquals(second, controller.activeEnterFor(5)?.id)
        controller.syncWithMasks(listOf(IndexedValue(5, square), IndexedValue(12, strip)), true)
        assertNull(controller.activeEnterFor(5))
        assertEquals(token, controller.activeEnters.single().id)
        controller.syncWithMasks(emptyList(), true)
        assertFalse(controller.hasActiveMotions)
    }

    @Test
    fun duplicateRequestCanBindOnlyToANewIndex() {
        val controller = RedactionMotionController<String>()
        val original = listOf(IndexedValue(4, strip))
        controller.expectAdd(strip, directions[0], true, true, setOf(4))
        controller.syncWithMasks(original, true)
        assertFalse(controller.hasActiveMotions)
        controller.syncWithMasks(original + IndexedValue(7, strip), true)
        assertEquals(7, controller.activeEnters.single().boundIndex)
    }

    @Test
    fun adjacentRemovalsPreserveStackOrderWhenExitsShareASlot() {
        val controller = RedactionMotionController<String>()
        // [A B C D E F] → [A B C E F] → [A C E F] → [A E F].
        controller.onMaskRemoved(3, square, 3, false, "D", true)
        controller.onMaskRemoved(1, strip, 1, false, "B", true)
        assertEquals(listOf(1, 2), controller.activeExits.map { it.zSlot })
        controller.onMaskRemoved(1, square, 1, false, "C", true)
        assertEquals(listOf("B", "C", "D"), controller.activeExits.map { it.style })
        assertEquals(listOf(1, 1, 1), controller.activeExits.map { it.zSlot })
    }

    @Test
    fun clearingRejectedAddsUsesTheirTokenAndNeverCancelsANewerRequest() {
        val controller = RedactionMotionController<String>()
        val rejected = controller.expectAdd(strip, directions[0], true, true)
        val current = controller.expectAdd(square, directions[0], true, true)
        assertTrue(current > rejected)
        controller.clearPendingEnter(rejected)
        controller.syncWithMasks(listOf(IndexedValue(0, strip)), true)
        assertEquals(current, controller.pendingEnterToken)
        controller.clearPendingEnter(current)
        controller.syncWithMasks(listOf(IndexedValue(1, square)), true)
        assertFalse(controller.hasActiveMotions)
        assertEquals(0L, controller.pendingEnterToken)
    }

    @Test
    fun removingAnEarlierMaskShiftsOnlyLaterBindingsAndCapturesExitAppearance() {
        val controller = RedactionMotionController<String>()
        val masks = listOf(IndexedValue(0, strip), IndexedValue(2, square))
        controller.expectAdd(strip, directions[0], false, true)
        controller.syncWithMasks(masks, true)
        controller.expectAdd(square, directions[1], true, true)
        controller.syncWithMasks(masks, true)
        controller.advanceFrame(100L, 1f)
        controller.advanceFrame(100_000_100L, 1f)
        val first = controller.activeEnterFor(0)
        val later = requireNotNull(controller.activeEnterFor(2))
        val removed = IntRect(5, 10, 15, 30)
        controller.onMaskRemoved(1, removed, 7, true, "dots", true)
        controller.syncWithMasks(listOf(IndexedValue(0, strip), IndexedValue(1, square)), true)
        assertEquals(first, controller.activeEnterFor(0))
        assertEquals(later.copy(boundIndex = 1), controller.activeEnterFor(1))
        assertNull(controller.activeEnterFor(2))
        val exit = controller.activeExits.single()
        assertEquals(ActiveExit(exit.id, removed, "dots", 7, true, 270, -1L, 0f), exit)
    }

    @Test
    fun removalAtTheDrawThresholdErasesAndEarlierRemovalSettlesImmediately() {
        fun removedAt(nanos: Long): RedactionMotionController<String> {
            val controller = RedactionMotionController<String>()
            controller.expectAdd(strip, directions[0], true, true)
            controller.syncWithMasks(listOf(IndexedValue(0, strip)), true)
            controller.advanceFrame(0L, 1f)
            controller.advanceFrame(nanos, 1f)
            controller.onMaskRemoved(0, strip, 0, false, "black", true)
            assertTrue(controller.activeEnters.isEmpty())
            return controller
        }
        assertFalse(removedAt(0L).hasActiveMotions)
        assertFalse(removedAt(31_499_000L).hasActiveMotions)
        assertEquals(250, removedAt(31_500_000L).activeExits.single().durationMs)
        assertTrue(removedAt(200_000_000L).hasActiveMotions)
    }

    @Test
    fun undoCancelsMatchingExitsOnlyWhenAcceptedBySync() {
        for (enabled in listOf(true, false)) {
            val controller = RedactionMotionController<String>()
            for (rect in listOf(strip, square, strip)) controller.onMaskRemoved(0, rect, 0, false, "black", true)
            controller.advanceFrame(0L, 1f)
            controller.advanceFrame(20_000_000L, 1f)
            val token = controller.expectAdd(strip, directions[0], false, enabled)
            assertEquals(enabled, token > 0L)
            // Before sync confirms the new mask, in-flight exits stay intact (so a rejected add never cuts them off).
            assertEquals(3, controller.activeExits.size)
            controller.syncWithMasks(listOf(IndexedValue(0, strip)), enabled)
            assertEquals(enabled, controller.activeEnterFor(0) != null)
            if (enabled) {
                assertEquals(square, controller.activeExits.single().rect)
            } else {
                assertTrue(controller.activeExits.isEmpty())
            }
        }
    }

    @Test
    fun expectRemoveCommitsOnMatchingSyncAndIgnoresRejectedRemovals() {
        val controller = RedactionMotionController<String>()
        val initial = listOf(IndexedValue(0, strip), IndexedValue(1, square))
        controller.expectAdd(square, directions[0], false, true, setOf(0))
        controller.syncWithMasks(initial, true)
        controller.advanceFrame(0L, 1f)
        controller.advanceFrame(50_000_000L, 1f)
        val afterRemove = listOf(IndexedValue(0, square))
        val rejected = controller.expectRemove(0, strip, 0, true, "black", afterRemove, true)
        assertEquals(rejected, controller.pendingExitToken)
        // Caller rejects removal: masks stay unchanged, so no exit spawns and active enters stay bound at 1.
        controller.syncWithMasks(initial, true)
        assertTrue(controller.activeExits.isEmpty())
        assertEquals(1, controller.activeEnters.single().boundIndex)
        controller.clearPendingExit(rejected)
        assertEquals(0L, controller.pendingExitToken)

        // Accepted removal commits the exit and shifts later active enters before reconciliation.
        val accepted = controller.expectRemove(0, strip, 0, true, "black", afterRemove, true)
        assertTrue(accepted > rejected)
        controller.syncWithMasks(afterRemove, true)
        assertEquals(0L, controller.pendingExitToken)
        assertEquals(strip, controller.activeExits.single().rect)
        assertEquals(0, controller.activeEnters.single().boundIndex)
    }

    @Test
    fun membershipRevisionAdvancesOnlyOnMembershipChanges() {
        val controller = RedactionMotionController<String>()
        val initialRev = controller.membershipRevision
        controller.expectAdd(strip, directions[0], true, true)
        assertEquals(initialRev, controller.membershipRevision)
        controller.syncWithMasks(listOf(IndexedValue(0, strip)), true)
        val afterAdd = controller.membershipRevision
        assertTrue(afterAdd > initialRev)

        controller.advanceFrame(0L, 1f)
        controller.advanceFrame(100_000_000L, 1f)
        assertEquals(afterAdd, controller.membershipRevision)

        controller.advanceFrame(250_000_000L, 1f)
        val afterExpire = controller.membershipRevision
        assertTrue(afterExpire > afterAdd)
        assertFalse(controller.hasActiveMotions)
    }

    @Test
    fun exitsEvictInFifoOrderAndLaterExitsKeepTheirOwnFrameOrigins() {
        val controller = RedactionMotionController<Int>()
        for (i in 0..14) {
            controller.onMaskRemoved(0, strip, i, false, i, true)
            controller.advanceFrame(i * 1_000_000L, 1f)
        }
        assertEquals((3..14).toList(), controller.activeExits.map { it.style })
        assertEquals(12, controller.activeExits.map { it.id }.distinct().size)
        assertEquals(0f, controller.activeExits.last().progress, 0f)
        assertTrue(controller.advanceFrame(253_000_000L, 1f))
        assertEquals((4..14).toList(), controller.activeExits.map { it.zSlot })
        assertFalse(controller.advanceFrame(264_000_000L, 1f))
    }

    private fun busyController(): RedactionMotionController<String> {
        val controller = RedactionMotionController<String>()
        controller.onMaskRemoved(0, square, 0, true, "dots", true)
        controller.expectAdd(strip, directions[0], true, true)
        controller.syncWithMasks(listOf(IndexedValue(0, strip)), true)
        controller.expectAdd(IntRect(1, 1, 2, 2), directions[0], false, true)
        return controller
    }

    @Test
    fun framesHonorDurationScaleAndPruneDrawAndEraseIndependently() {
        val controller = busyController()
        val start = 4_000_000_000L
        assertTrue(controller.advanceFrame(start, 2f))
        assertEquals(start, controller.activeEnters.single().startFrameNanos)
        assertEquals(0f, controller.activeExits.single().progress, 0f)
        assertTrue(controller.advanceFrame(start + 210_000_000L, 2f))
        assertEquals(0.5f, controller.activeEnters.single().progress, 0f)
        assertEquals(210f / 580f, controller.activeExits.single().progress, 1e-6f)
        assertTrue(controller.advanceFrame(start + 420_000_000L, 2f))
        assertTrue(controller.activeEnters.isEmpty())
        assertFalse(controller.advanceFrame(start + 580_000_000L, 2f))
        assertTrue(controller.activeExits.isEmpty())
    }

    @Test
    fun clearDisableAndZeroDurationScaleSettleAllActiveAndPendingWork() {
        fun assertSettled(controller: RedactionMotionController<String>) {
            assertFalse(controller.hasActiveMotions)
            assertEquals(0L, controller.pendingEnterToken)
            assertTrue(controller.activeEnters.isEmpty() && controller.activeExits.isEmpty())
        }
        assertSettled(busyController().apply { clearAll() })
        assertSettled(busyController().apply { syncWithMasks(emptyList(), false) })
        assertSettled(busyController().apply { assertFalse(advanceFrame(20L, 0f)) })
        val controller = RedactionMotionController<String>()
        controller.expectAdd(square, directions[1], true, true)
        assertEquals(0L, controller.expectAdd(strip, directions[0], false, false))
        controller.syncWithMasks(listOf(IndexedValue(0, strip)), false)
        controller.onMaskRemoved(0, strip, 0, true, "dots", false)
        assertSettled(controller)
    }

    private fun assertOffset(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 1e-3f)
        assertEquals(expected.y, actual.y, 1e-3f)
    }
}
