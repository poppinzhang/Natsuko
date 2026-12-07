package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Rect
import com.poppinzhang.natsuko.model.MergeDirection
import com.poppinzhang.natsuko.model.MergeGridLayout
import com.poppinzhang.natsuko.processing.ImageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeMotionTest {
    private val mixed = listOf(ImageSize(120, 80), ImageSize(60, 160), ImageSize(30, 20))
    private val five = mixed + listOf(ImageSize(200, 200), ImageSize(90, 40))
    private val stages = listOf(360f to 520f, 640f to 260f)

    @Test
    fun piecesRestForAMomentThenPartAndSettle() {
        val hold = MergeMotion.OPEN_HOLD_MS.toFloat() / MergeMotion.OPEN_MS
        assertEquals(0f, MergeMotion.opening(0f), 0f)
        assertEquals(0f, MergeMotion.opening(hold), 0f)
        assertEquals(1f, MergeMotion.opening(1f), 0f)
        val steps = (0..100).map { MergeMotion.opening(it / 100f) }
        assertTrue(steps.zipWithNext().all { (earlier, later) -> later >= earlier })
        // Decelerating: most of the distance is covered in the first half of the move.
        assertTrue(MergeMotion.opening(hold + (1f - hold) / 2f) > 0.8f)
    }

    @Test
    fun snapAcceleratesIntoAHardStopAndReboundsOnce() {
        val hit = MergeMotion.SNAP_HIT_MS.toFloat() / MergeMotion.SNAP_MS
        val reboundEnd = (MergeMotion.SNAP_HIT_MS + MergeMotion.SNAP_REBOUND_MS).toFloat() / MergeMotion.SNAP_MS
        assertEquals(1f, MergeMotion.closing(0f), 0f)
        assertEquals(0f, MergeMotion.closing(hit), 0.0001f)

        val approach = (0..20).map { MergeMotion.closing(hit * it / 20f) }
        val travelled = approach.zipWithNext().map { (earlier, later) -> earlier - later }
        assertTrue("The pieces must only close in", travelled.all { it > 0f })
        assertTrue("Each step must be longer than the one before", travelled.zipWithNext().all { (a, b) -> b > a })
        // No easing out: the last step before contact is the fastest of all.
        assertTrue(travelled.last() > 1.9f / 20f)

        assertEquals(MergeMotion.REBOUND, MergeMotion.closing((hit + reboundEnd) / 2f), 0.0001f)
        assertTrue(MergeMotion.REBOUND < 0.2f)
        for (tick in 0..20) {
            val rebound = MergeMotion.closing(hit + (reboundEnd - hit) * tick / 20f)
            assertTrue(rebound in 0f..MergeMotion.REBOUND + 0.0001f)
        }
        for (tick in 0..10) assertEquals(0f, MergeMotion.closing(reboundEnd + (1f - reboundEnd) * tick / 10f), 0.0001f)
        assertEquals(0f, MergeMotion.closing(1f), 0f)
    }

    @Test
    fun outlinesStartInOrderAndCloseTheirFirstLapTogether() {
        for (count in listOf(1, 2, 3, 9, 100)) {
            for (tick in 0..100) {
                val progress = tick / 100f
                val outlines = (0 until count).map { MergeMotion.traceProgress(progress, it, count) }
                assertTrue(outlines.all { it in 0f..1f })
                assertTrue(outlines.zipWithNext().all { (earlier, later) -> earlier >= later })
                if (tick == 0 || tick == 100) outlines.forEach { assertEquals(progress, it, 0f) }
                if (tick in 1..99) assertTrue(outlines.first() > 0f && outlines.last() < 1f)
            }
            if (count > 1) {
                assertEquals(0f, MergeMotion.traceProgress(0.2f, count - 1, count), 0f)
                assertTrue(MergeMotion.traceProgress(0.2f, 0, count) > 0.2f)
            }
        }
    }

    @Test
    fun outlinesRideIntoTheCollisionFlashAndFadeAway() {
        val hit = MergeMotion.SNAP_HIT_MS.toFloat() / MergeMotion.SNAP_MS
        for (tick in 0..10) {
            assertEquals(1f, MergeMotion.traceAlpha(hit * tick / 10f), 0f)
            assertEquals(0f, MergeMotion.impactFlash(hit * tick / 10f), 0f)
        }
        val fading = (0..10).map { MergeMotion.traceAlpha(hit + (1f - hit) * it / 10f) }
        assertTrue(fading.zipWithNext().all { (earlier, later) -> later < earlier })
        assertEquals(0f, MergeMotion.traceAlpha(1f), 0.0001f)
        assertTrue(MergeMotion.impactFlash(hit + 0.2f) > 0.5f)
        assertEquals(0f, MergeMotion.impactFlash(1f), 0f)
    }

    @Test
    fun circlingSparkWrapsFromWhereTheOutlineFinishedAndFadesBeforeEachLapEnds() {
        assertEquals(0f, MergeMotion.lap(0.4f, 0.4f), 0f)
        assertEquals(0.3f, MergeMotion.lap(0.2f, 0.9f), 0.0001f)
        assertEquals(0.5f, MergeMotion.lap(0.9f, 0.4f), 0.0001f)
        assertTrue(MergeMotion.cometAlpha(0f) > 0f)
        assertEquals(MergeMotion.cometAlpha(0f), MergeMotion.cometAlpha(0.8f), 0f)
        assertTrue(MergeMotion.cometAlpha(0.95f) < MergeMotion.cometAlpha(0.8f))
        assertEquals(0f, MergeMotion.cometAlpha(1f), 0f)
    }

    @Test
    fun previewedPiecesReproduceTheConfigurationPreviewAndTileItsCanvas() {
        forEachLayout { sizes, direction, spacing, width, height ->
            val layout = mergeStageLayout(sizes, direction, spacing, width, height, 14f, 40f)
            val plan = mergePreviewLayout(sizes, direction, width.toInt(), height.toInt(), spacing)
            val canvas = layout.previewed
            assertEquals(plan.width.toFloat(), canvas.width, 0f)
            assertEquals(plan.height.toFloat(), canvas.height, 0f)
            assertEquals(width / 2f, canvas.center.x, 0.5f)
            assertEquals(height / 2f, canvas.center.y, 0.5f)

            val columns = columns(direction, sizes.size)
            assertEquals(0, layout.pieces.size % columns)
            assertTrue(layout.pieces.size >= sizes.size && layout.pieces.size < sizes.size + columns)
            layout.pieces.forEachIndexed { index, piece ->
                val placement = plan.placements.getOrNull(index)
                if (placement == null) {
                    assertNull("Cell $index has no image", piece.image)
                    assertNull(piece.imageIn(piece.separated))
                } else {
                    val expected = Rect(
                        canvas.left + placement.left, canvas.top + placement.top,
                        canvas.left + placement.left + placement.width, canvas.top + placement.top + placement.height,
                    )
                    assertEquals(expected, piece.image)
                    assertEquals(expected, piece.imageIn(piece.previewed))
                    assertContains(piece.previewed, expected, 0.51f)
                }
            }
            assertTiles(canvas, layout.pieces.map { it.previewed }, columns, 0f)
        }
    }

    @Test
    fun mergedPiecesTileTheSameCanvasReducedAroundTheMiddleOfTheStage() {
        forEachLayout { sizes, direction, spacing, width, height ->
            val layout = mergeStageLayout(sizes, direction, spacing, width, height, 14f, 40f)
            val canvas = layout.merged
            assertEquals(width / 2f, canvas.center.x, 0.01f)
            assertEquals(height / 2f, canvas.center.y, 0.01f)
            // The result page continues from this rectangle, so it must keep the merged proportions.
            assertEquals(layout.previewed.width / layout.previewed.height, canvas.width / canvas.height, 0.001f)
            assertTrue(canvas.width <= layout.previewed.width + 0.001f)
            val scale = canvas.width / layout.previewed.width
            layout.pieces.forEach { piece ->
                assertEquals(piece.previewed.width * scale, piece.merged.width, 0.01f)
                assertEquals(piece.previewed.height * scale, piece.merged.height, 0.01f)
                piece.imageIn(piece.merged)?.let { assertContains(piece.merged, it, 0.51f) }
            }
            assertTiles(canvas, layout.pieces.map { it.merged }, columns(direction, sizes.size), 0.001f)
        }
    }

    @Test
    fun separatedPiecesOnlySlideApartByOneVisibleGapAndStayInsideTheMargin() {
        forEachLayout { sizes, direction, spacing, width, height ->
            val margin = 14f
            val layout = mergeStageLayout(sizes, direction, spacing, width, height, margin, 40f)
            val columns = columns(direction, sizes.size)
            val gaps = mutableListOf<Float>()
            layout.pieces.forEachIndexed { index, piece ->
                val apart = piece.separated
                assertTrue(apart.width > 0f && apart.height > 0f)
                assertTrue(apart.left >= margin - 0.01f && apart.right <= width - margin + 0.01f)
                assertTrue(apart.top >= margin - 0.01f && apart.bottom <= height - margin + 0.01f)
                // The collision is a pure slide: a piece keeps its size from apart to merged.
                assertEquals(piece.merged.width, apart.width, 0.001f)
                assertEquals(piece.merged.height, apart.height, 0.001f)
                piece.imageIn(apart)?.let { assertContains(apart, it, 0.51f) }
                if (index % columns > 0) gaps += apart.left - layout.pieces[index - 1].separated.right
                if (index >= columns) gaps += apart.top - layout.pieces[index - columns].separated.bottom
            }
            if (sizes.size > 1) {
                assertTrue(gaps.isNotEmpty())
                assertTrue("Pieces must be visibly apart", gaps.all { it > 1f && it <= 40.001f })
                assertEquals(gaps.min(), gaps.max(), 0.01f)
            } else {
                // A single image has nothing to collide with: it only steps back to make room for its outline.
                val only = layout.pieces.single()
                assertEquals(only.merged, only.separated)
                assertTrue(only.separated.width < only.previewed.width)
            }
            // The whole arrangement is centred, so the pieces close in on the middle of the stage.
            assertEquals(width / 2f, (layout.pieces.minOf { it.separated.left } + layout.pieces.maxOf { it.separated.right }) / 2f, 0.01f)
            assertEquals(height / 2f, (layout.pieces.minOf { it.separated.top } + layout.pieces.maxOf { it.separated.bottom }) / 2f, 0.01f)
        }
    }

    @Test
    fun manyPiecesShareACappedGapInsteadOfShrinkingAway() {
        val sizes = List(100) { ImageSize(400, 300) }
        for (direction in MergeDirection.entries) {
            val layout = mergeStageLayout(sizes, direction, 0, 360f, 520f, 14f, 40f)
            val first = layout.pieces.first()
            assertTrue(first.separated.width >= first.previewed.width * 0.6f)
            assertNotNull(first.image)
        }
    }

    private fun forEachLayout(check: (List<ImageSize>, MergeDirection, Int, Float, Float) -> Unit) {
        for (sizes in listOf(mixed, five, mixed.take(1), List(9) { ImageSize(64, 48) })) {
            for (direction in MergeDirection.entries) {
                for (spacing in listOf(0, 37)) {
                    for ((width, height) in stages) check(sizes, direction, spacing, width, height)
                }
            }
        }
    }

    private fun columns(direction: MergeDirection, count: Int) = when (direction) {
        MergeDirection.HORIZONTAL -> count
        MergeDirection.VERTICAL -> 1
        MergeDirection.GRID -> MergeGridLayout.columnCount(count)
    }

    /** Neighbours share their seam, so the cells leave no slit and no overlap inside [canvas]. */
    private fun assertTiles(canvas: Rect, cells: List<Rect>, columns: Int, tolerance: Float) {
        cells.forEachIndexed { index, cell ->
            assertEquals(if (index % columns > 0) cells[index - 1].right else canvas.left, cell.left, tolerance)
            assertEquals(if (index >= columns) cells[index - columns].bottom else canvas.top, cell.top, tolerance)
            if (index % columns == columns - 1) assertEquals(canvas.right, cell.right, tolerance)
            if (index >= cells.size - columns) assertEquals(canvas.bottom, cell.bottom, tolerance)
        }
    }

    private fun assertContains(outer: Rect, inner: Rect, tolerance: Float) {
        assertTrue(
            "$inner must lie inside $outer",
            inner.left >= outer.left - tolerance && inner.top >= outer.top - tolerance &&
                inner.right <= outer.right + tolerance && inner.bottom <= outer.bottom + tolerance,
        )
    }
}
