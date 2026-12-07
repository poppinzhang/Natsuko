package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.model.VisibleWatermarkOptions
import com.poppinzhang.natsuko.model.VisibleWatermarkSpacing
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class VisibleWatermarkLayoutTest {
    @Test
    fun textSizeIsProportionalToTheShorterEdge() {
        assertEquals(54f, VisibleWatermarkLayout.computeTextSizePx(1080, 2400, 5), EPSILON)
        assertEquals(54f, VisibleWatermarkLayout.computeTextSizePx(2400, 1080, 5), EPSILON)
        assertEquals(108f, VisibleWatermarkLayout.computeTextSizePx(2160, 4800, 5), EPSILON)
        assertEquals(162f, VisibleWatermarkLayout.computeTextSizePx(1080, 1080, 15), EPSILON)
    }

    @Test
    fun textSizePercentIsClampedToTheSupportedRange() {
        assertEquals(20f, VisibleWatermarkLayout.computeTextSizePx(1000, 1000, 0), EPSILON)
        assertEquals(20f, VisibleWatermarkLayout.computeTextSizePx(1000, 1000, -5), EPSILON)
        assertEquals(150f, VisibleWatermarkLayout.computeTextSizePx(1000, 1000, 40), EPSILON)
    }

    @Test
    fun textSizeKeepsALegibleFloorWithoutOutgrowingTinyImages() {
        assertEquals(12f, VisibleWatermarkLayout.computeTextSizePx(200, 300, 2), EPSILON)
        assertEquals(5f, VisibleWatermarkLayout.computeTextSizePx(10, 400, 2), EPSILON)
        assertEquals(1f, VisibleWatermarkLayout.computeTextSizePx(1, 1, 15), EPSILON)
        assertEquals(1f, VisibleWatermarkLayout.computeTextSizePx(0, 0, 5), EPSILON)
    }

    @Test
    fun invalidDimensionsProduceNoPlacements() {
        val options = VisibleWatermarkOptions()
        assertTrue(VisibleWatermarkLayout.computePlacements(0, 100, 50f, 10f, options).isEmpty())
        assertTrue(VisibleWatermarkLayout.computePlacements(100, -1, 50f, 10f, options).isEmpty())
        assertTrue(VisibleWatermarkLayout.computePlacements(100, 100, 0f, 10f, options).isEmpty())
        assertTrue(VisibleWatermarkLayout.computePlacements(100, 100, 50f, -1f, options).isEmpty())
        assertTrue(VisibleWatermarkLayout.computePlacements(100, 100, Float.NaN, 10f, options).isEmpty())
        assertTrue(VisibleWatermarkLayout.computePlacements(100, 100, 50f, Float.POSITIVE_INFINITY, options).isEmpty())
    }

    @Test
    fun tiledStampsCoverTheWholeImageIncludingCornersAtEveryAngle() {
        for ((width, height) in listOf(1080 to 2400, 2400 to 1080, 1000 to 1000, 640 to 128)) {
            for (rotation in listOf(-90, -60, -30, 0, 15, 45, 90)) {
                for (spacing in VisibleWatermarkSpacing.entries) {
                    val textHeight = VisibleWatermarkLayout.computeTextSizePx(width, height, 5)
                    val textWidth = textHeight * 6f
                    val options = VisibleWatermarkOptions(rotationDegrees = rotation, spacing = spacing)
                    val placements = VisibleWatermarkLayout.computePlacements(width, height, textWidth, textHeight, options)
                    val label = "${width}x$height rotation=$rotation spacing=$spacing"
                    assertTrue(label, placements.size in 1..VisibleWatermarkLayout.MAX_TILED_STAMPS)
                    assertTrue(label, placements.all { it.rotationDegrees == rotation.toFloat() })

                    // A point is covered when it is no farther from a stamp than one full lattice cell.
                    val minDim = minOf(width, height)
                    val stepX = maxOf(textWidth + textHeight * 1.4f, minDim * 0.22f) * spacing.factor
                    val stepY = maxOf(textHeight * 3f, minDim * 0.16f) * spacing.factor
                    val reach = hypot(stepX, stepY)
                    for (fx in 0..8) {
                        for (fy in 0..8) {
                            val x = width * fx / 8f
                            val y = height * fy / 8f
                            val nearest = placements.minOf { hypot(it.cx - x, it.cy - y) }
                            assertTrue("$label leaves ($x, $y) bare: $nearest > $reach", nearest <= reach)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun tiledStampsAllTouchTheImage() {
        val textWidth = 320f
        val textHeight = 54f
        val margin = hypot(textWidth, textHeight) * 0.6f
        val placements = VisibleWatermarkLayout.computePlacements(1080, 2400, textWidth, textHeight, VisibleWatermarkOptions())
        assertTrue(placements.isNotEmpty())
        placements.forEach {
            assertTrue(it.toString(), it.cx >= -margin - EPSILON && it.cx <= 1080 + margin + EPSILON)
            assertTrue(it.toString(), it.cy >= -margin - EPSILON && it.cy <= 2400 + margin + EPSILON)
        }
    }

    @Test
    fun tiledLatticeIsCenteredAndDeterministic() {
        val options = VisibleWatermarkOptions(rotationDegrees = -30)
        val first = VisibleWatermarkLayout.computePlacements(1080, 2400, 300f, 54f, options)
        val second = VisibleWatermarkLayout.computePlacements(1080, 2400, 300f, 54f, options)
        assertEquals(first, second)
        assertTrue("A stamp sits on the image center", first.any { it.cx == 540f && it.cy == 1200f })
    }

    @Test
    fun denserSpacingProducesMoreStamps() {
        fun count(spacing: VisibleWatermarkSpacing) = VisibleWatermarkLayout.computePlacements(
            1080,
            2400,
            300f,
            54f,
            VisibleWatermarkOptions(spacing = spacing),
        ).size

        val compact = count(VisibleWatermarkSpacing.COMPACT)
        val normal = count(VisibleWatermarkSpacing.NORMAL)
        val sparse = count(VisibleWatermarkSpacing.SPARSE)
        assertTrue("$compact > $normal > $sparse", compact > normal && normal > sparse)
    }

    @Test
    fun tiledStampCountStaysBoundedForPathologicalAspectRatios() {
        val cases = listOf(
            Triple(8192, 8, 4f),
            Triple(8, 8192, 4f),
            Triple(100_000, 1, 1f),
            Triple(1, 100_000, 1f),
            Triple(8192, 8192, 1f),
            Triple(50_000, 50_000, 0.5f),
        )
        for ((width, height, textHeight) in cases) {
            for (rotation in listOf(-90, -30, 0, 45)) {
                for (spacing in VisibleWatermarkSpacing.entries) {
                    val started = System.nanoTime()
                    val placements = VisibleWatermarkLayout.computePlacements(
                        width,
                        height,
                        textHeight * 4f,
                        textHeight,
                        VisibleWatermarkOptions(rotationDegrees = rotation, spacing = spacing),
                    )
                    val elapsedMs = (System.nanoTime() - started) / 1_000_000
                    val label = "${width}x$height rotation=$rotation spacing=$spacing"
                    assertTrue("$label: ${placements.size}", placements.size in 1..VisibleWatermarkLayout.MAX_TILED_STAMPS)
                    assertTrue("$label took $elapsedMs ms", elapsedMs < 2_000)
                }
            }
        }
    }

    @Test
    fun rotationIsClampedToTheSupportedRange() {
        for (placement in WatermarkPlacement.entries) {
            val high = VisibleWatermarkLayout.computePlacements(
                800, 600, 200f, 40f, VisibleWatermarkOptions(placement = placement, rotationDegrees = 270),
            )
            val low = VisibleWatermarkLayout.computePlacements(
                800, 600, 200f, 40f, VisibleWatermarkOptions(placement = placement, rotationDegrees = -400),
            )
            assertTrue(high.all { it.rotationDegrees == WatermarkOptions.MAX_ROTATION.toFloat() })
            assertTrue(low.all { it.rotationDegrees == WatermarkOptions.MIN_ROTATION.toFloat() })
        }
    }

    @Test
    fun singlePlacementsUseProportionalPadding() {
        fun place(placement: WatermarkPlacement) = VisibleWatermarkLayout.computePlacements(
            1000,
            800,
            200f,
            40f,
            VisibleWatermarkOptions(placement = placement, rotationDegrees = 0),
        ).single()

        // pad = max(800 * 0.045, 40 * 0.65) = 36; half extents are 100 × 20.
        assertEquals(WatermarkDrawPlacement(500f, 400f, 0f), place(WatermarkPlacement.CENTER))
        assertEquals(WatermarkDrawPlacement(136f, 56f, 0f), place(WatermarkPlacement.TOP_LEFT))
        assertEquals(WatermarkDrawPlacement(864f, 56f, 0f), place(WatermarkPlacement.TOP_RIGHT))
        assertEquals(WatermarkDrawPlacement(136f, 744f, 0f), place(WatermarkPlacement.BOTTOM_LEFT))
        assertEquals(WatermarkDrawPlacement(864f, 744f, 0f), place(WatermarkPlacement.BOTTOM_RIGHT))
    }

    @Test
    fun tallTextUsesTextHeightForPadding() {
        val placement = VisibleWatermarkLayout.computePlacements(
            1000,
            1000,
            300f,
            100f,
            VisibleWatermarkOptions(placement = WatermarkPlacement.TOP_LEFT, rotationDegrees = 0),
        ).single()
        // pad = max(45, 65) = 65.
        assertEquals(215f, placement.cx, EPSILON)
        assertEquals(115f, placement.cy, EPSILON)
    }

    @Test
    fun rotatedSinglePlacementsStayInsideTheFrame() {
        val singles = WatermarkPlacement.entries - WatermarkPlacement.TILED
        for ((width, height) in listOf(1080 to 2400, 2400 to 1080, 300 to 300)) {
            for (rotation in WatermarkOptions.MIN_ROTATION..WatermarkOptions.MAX_ROTATION step 15) {
                for (placement in singles) {
                    val textHeight = VisibleWatermarkLayout.computeTextSizePx(width, height, 8)
                    val textWidth = textHeight * 5f
                    val stamp = VisibleWatermarkLayout.computePlacements(
                        width,
                        height,
                        textWidth,
                        textHeight,
                        VisibleWatermarkOptions(placement = placement, rotationDegrees = rotation),
                    ).single()
                    val label = "${width}x$height rotation=$rotation placement=$placement"
                    assertEquals(label, rotation.toFloat(), stamp.rotationDegrees)
                    rotatedCorners(stamp, textWidth, textHeight).forEach { (x, y) ->
                        assertTrue("$label x=$x", x >= -EPSILON && x <= width + EPSILON)
                        assertTrue("$label y=$y", y >= -EPSILON && y <= height + EPSILON)
                    }
                }
            }
        }
    }

    @Test
    fun cornerPlacementsMirrorEachOther() {
        fun place(placement: WatermarkPlacement) = VisibleWatermarkLayout.computePlacements(
            1200,
            900,
            260f,
            48f,
            VisibleWatermarkOptions(placement = placement, rotationDegrees = -20),
        ).single()

        val topLeft = place(WatermarkPlacement.TOP_LEFT)
        val bottomRight = place(WatermarkPlacement.BOTTOM_RIGHT)
        val topRight = place(WatermarkPlacement.TOP_RIGHT)
        val bottomLeft = place(WatermarkPlacement.BOTTOM_LEFT)
        assertEquals(1200f, topLeft.cx + bottomRight.cx, EPSILON)
        assertEquals(900f, topLeft.cy + bottomRight.cy, EPSILON)
        assertEquals(topLeft.cy, topRight.cy, EPSILON)
        assertEquals(topLeft.cx, bottomLeft.cx, EPSILON)
    }

    @Test
    fun textLargerThanTheFrameIsCentered() {
        val placement = VisibleWatermarkLayout.computePlacements(
            200,
            100,
            400f,
            30f,
            VisibleWatermarkOptions(placement = WatermarkPlacement.BOTTOM_RIGHT, rotationDegrees = 0),
        ).single()
        assertEquals(100f, placement.cx, EPSILON)
        // The text still fits vertically: pad = max(4.5, 19.5), so cy = 100 - 19.5 - 15.
        assertEquals(65.5f, placement.cy, EPSILON)
    }

    private fun rotatedCorners(
        placement: WatermarkDrawPlacement,
        textWidth: Float,
        textHeight: Float,
    ): List<Pair<Float, Float>> {
        val radians = Math.toRadians(placement.rotationDegrees.toDouble())
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        return listOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f).map { (sx, sy) ->
            val dx = sx * textWidth / 2f
            val dy = sy * textHeight / 2f
            (placement.cx + dx * cos - dy * sin) to (placement.cy + dx * sin + dy * cos)
        }
    }

    private companion object {
        const val EPSILON = 0.01f
    }
}
