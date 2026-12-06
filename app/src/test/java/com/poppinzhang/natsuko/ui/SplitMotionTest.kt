package com.poppinzhang.natsuko.ui

import com.poppinzhang.natsuko.model.SplitDirection
import com.poppinzhang.natsuko.model.SplitMode
import com.poppinzhang.natsuko.model.SplitOptions
import com.poppinzhang.natsuko.processing.ImageSplitGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitMotionTest {
    @Test
    fun verticalGuidesAdvanceTogetherAndHorizontalGuidesAppearInOrder() {
        for (count in 2..20) {
            for (direction in SplitDirection.entries) {
                val plan = ImageSplitGeometry.resolve(300, 200, SplitOptions(direction, count))!!
                for (tick in 0..100) {
                    val progress = tick / 100f
                    val lines = plan.dividers.indices.map { SplitMotion.lineProgress(progress, it, plan) }
                    assertTrue(lines.all { it in 0f..1f })
                    assertTrue(lines.zipWithNext().all { (upper, lower) -> upper >= lower })
                    if (direction == SplitDirection.HORIZONTAL) assertTrue(lines.all { it == progress })
                    if (tick == 0 || tick == 100) lines.forEach { assertEquals(progress, it, 0.00001f) }
                    if (direction == SplitDirection.VERTICAL && count > 2 && tick == 50) {
                        assertEquals(1f, lines.first(), 0f)
                        assertEquals(0f, lines.last(), 0f)
                    }
                }
            }
        }
    }

    @Test
    fun snapOpensImmediatelyOvershootsThenSettlesExactly() {
        assertEquals(0f, SplitMotion.separation(0f), 0f)
        assertTrue(SplitMotion.separation(16f / SplitMotion.SNAP_MS) > 0.5f)
        assertEquals(SplitMotion.OVERSHOOT, SplitMotion.separation(SplitMotion.SNAP_PEAK_MS.toFloat() / SplitMotion.SNAP_MS), 0.0001f)
        assertTrue(SplitMotion.separation(0.75f) in 1f..SplitMotion.OVERSHOOT)
        assertEquals(1f, SplitMotion.separation(1f), 0f)
    }

    @Test
    fun joinedAndSeparatedPiecesUseExportCoordinatesAndFitInBothOrientations() {
        for (direction in SplitDirection.entries) {
            for (parts in listOf(2, 4, 20)) {
                val dividers = (1 until parts).map { (it.toDouble() / parts).let { x -> x * x } }
                val plan = ImageSplitGeometry.resolve(1200, 800, SplitOptions(direction, parts, SplitMode.FREE, 9, dividers))!!
                for ((width, height) in listOf(300f to 520f, 600f to 250f)) {
                    val layout = splitStageLayout(plan, width, height, 16f, 14f)
                    val horizontal = direction == SplitDirection.HORIZONTAL
                    plan.slices.forEachIndexed { i, slice ->
                        val (joined, separated) = layout.pieces[i]
                        assertEquals(layout.image.left + layout.image.width * slice.left / plan.sourceWidth, joined.left, 0.001f)
                        assertEquals(layout.image.top + layout.image.height * slice.top / plan.sourceHeight, joined.top, 0.001f)
                        assertTrue(separated.width > 0f && separated.height > 0f)
                        assertTrue(separated.left >= 15.999f && separated.right <= width - 15.999f)
                        assertTrue(separated.top >= 15.999f && separated.bottom <= height - 15.999f)
                        assertEquals(joined.width, separated.width, 0.001f)
                        assertEquals(joined.height, separated.height, 0.001f)
                        if (i > 0) {
                            val previous = layout.pieces[i - 1].separated
                            assertTrue(if (horizontal) separated.left > previous.right else separated.top > previous.bottom)
                        }
                    }
                }
            }
        }
    }
}
