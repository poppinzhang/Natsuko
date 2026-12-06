package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.poppinzhang.natsuko.processing.BlackBorderBounds
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropBorderAnimationGeometryTest {

    @Test
    fun stageLayoutPreservesAspectRatioForImageAndCroppedContent() {
        val bounds = BlackBorderBounds(left = 200, top = 400, right = 1800, bottom = 2600)
        val layout = CropBorderGeometry.computeLayout(
            sourceWidth = 2000,
            sourceHeight = 3000,
            bounds = bounds,
            canvasWidth = 1080f,
            canvasHeight = 1600f,
            margin = 60f,
        )

        assertTrue(layout.isReady)
        assertTrue(layout.hasBorder)
        assertEquals(2000f / 3000f, layout.imageRect.width / layout.imageRect.height, 1e-4f)
        assertEquals(bounds.width.toFloat() / bounds.height.toFloat(), layout.cropRect.width / layout.cropRect.height, 1e-4f)
        assertEquals(540f, layout.imageRect.center.x, 1e-3f)
        assertEquals(800f, layout.imageRect.center.y, 1e-3f)
        assertTrue(layout.cropRect.left > layout.imageRect.left && layout.cropRect.right < layout.imageRect.right)
        assertTrue(layout.cropRect.top > layout.imageRect.top && layout.cropRect.bottom < layout.imageRect.bottom)
    }

    @Test
    fun invalidDimensionsAndDegenerateBoundsAreHandledSafely() {
        assertFalse(
            CropBorderGeometry.computeLayout(1000, 1000, BlackBorderBounds(100, 100, 900, 900), 0f, 800f, 40f).isReady,
        )
        val inverted = CropBorderGeometry.computeLayout(1000, 800, BlackBorderBounds(600, 500, 200, 300), 600f, 600f, 20f)
        assertTrue(inverted.isReady)
        assertFalse(inverted.hasBorder)
        assertEquals(BlackBorderBounds(0, 0, 1000, 800), inverted.clampedBounds)
        assertEquals(inverted.imageRect, inverted.cropRect)
    }

    @Test
    fun noBorderProducesZeroStripsAndZeroShards() {
        val layout = CropBorderGeometry.computeLayout(1080, 1920, BlackBorderBounds(0, 0, 1080, 1920), 900f, 1400f, 48f)
        assertFalse(layout.hasBorder)
        assertTrue(CropBorderGeometry.partitionBorderStrips(layout).isEmpty())
        assertTrue(CropBorderGeometry.generateShards(layout, 720, 1280, 90f, 80f, 24f).isEmpty())
    }

    @Test
    fun onlyTrimmedEdgesGenerateShards() {
        val letterbox = CropBorderGeometry.computeLayout(1080, 2400, BlackBorderBounds(0, 360, 1080, 2040), 1000f, 1600f, 40f)
        val letterboxShards = CropBorderGeometry.generateShards(letterbox, 576, 1280, 90f, 80f, 24f)
        assertTrue(letterboxShards.isNotEmpty())
        assertEquals(setOf(BorderEdge.TOP, BorderEdge.BOTTOM), letterboxShards.map { it.edge }.toSet())

        val rightOnly = CropBorderGeometry.computeLayout(1600, 900, BlackBorderBounds(0, 0, 1300, 900), 1000f, 700f, 40f)
        val rightShards = CropBorderGeometry.generateShards(rightOnly, 1280, 720, 90f, 80f, 24f)
        assertTrue(rightShards.isNotEmpty())
        assertEquals(setOf(BorderEdge.RIGHT), rightShards.map { it.edge }.toSet())
    }

    @Test
    fun shardsTileDiscardedBordersNeverEnterCropMapExactSourcePixelsAndMoveOutward() {
        val layout = CropBorderGeometry.computeLayout(
            sourceWidth = 4000,
            sourceHeight = 3000,
            bounds = BlackBorderBounds(left = 400, top = 500, right = 3400, bottom = 2600),
            canvasWidth = 1000f,
            canvasHeight = 900f,
            margin = 50f,
        )
        val bitmapW = 1280
        val bitmapH = 960
        val discardedArea = rectArea(layout.imageRect) - rectArea(layout.cropRect)

        val strips = CropBorderGeometry.partitionBorderStrips(layout)
        assertEquals(4, strips.size)
        assertEquals(discardedArea, strips.sumOf { rectArea(it.rect).toDouble() }.toFloat(), discardedArea * 1e-4f)

        val shards = CropBorderGeometry.generateShards(layout, bitmapW, bitmapH, 96f, 84f, 24f)
        assertTrue(shards.isNotEmpty())
        assertTrue(shards.all { it.vertices.size == 3 })
        assertEquals(discardedArea, shards.sumOf { triangleArea(it.vertices).toDouble() }.toFloat(), discardedArea * 1e-3f)

        val crop = layout.cropRect
        val img = layout.imageRect
        val eps = 1e-2f
        val scaleX = img.width / bitmapW
        val scaleY = img.height / bitmapH

        for (shard in shards) {
            for (v in shard.vertices) {
                assertTrue(v.x in (img.left - eps)..(img.right + eps) && v.y in (img.top - eps)..(img.bottom + eps))
                val insideCrop = v.x > crop.left + eps && v.x < crop.right - eps && v.y > crop.top + eps && v.y < crop.bottom - eps
                assertFalse("Shard vertex entered preserved cropRect: $v vs $crop", insideCrop)
                assertTrue(v.x in (shard.dstRect.left - eps)..(shard.dstRect.right + eps))
                assertTrue(v.y in (shard.dstRect.top - eps)..(shard.dstRect.bottom + eps))
            }
            assertTrue(shard.srcRect.left in 0 until bitmapW && shard.srcRect.right in (shard.srcRect.left + 1)..bitmapW)
            assertTrue(shard.srcRect.top in 0 until bitmapH && shard.srcRect.bottom in (shard.srcRect.top + 1)..bitmapH)
            assertEquals(scaleX, shard.dstRect.width / shard.srcRect.width, 1e-3f)
            assertEquals(scaleY, shard.dstRect.height / shard.srcRect.height, 1e-3f)

            val outward = when (shard.edge) {
                BorderEdge.TOP -> -shard.velocity.y
                BorderEdge.BOTTOM -> shard.velocity.y
                BorderEdge.LEFT -> -shard.velocity.x
                BorderEdge.RIGHT -> shard.velocity.x
            }
            assertTrue("Shard on ${shard.edge} must move outward", outward > 0f)

            val atStart = CropBorderGeometry.evaluateShard(shard, 0f)
            assertEquals(0f, atStart.dx, 0f)
            assertEquals(0f, atStart.dy, 0f)
            assertEquals(1f, atStart.alpha, 0f)
            val atEnd = CropBorderGeometry.evaluateShard(shard, 1f)
            assertEquals(0f, atEnd.alpha, 1e-5f)
            assertEquals(0f, atEnd.rimAlpha, 1e-5f)
        }

        // Deterministic across repeated runs.
        assertEquals(shards, CropBorderGeometry.generateShards(layout, bitmapW, bitmapH, 96f, 84f, 24f))
    }

    @Test
    fun timelineSeparatesBorderBreakFromTraceOnlyAndSettlesCleanly() {
        assertTrue(CropBorderTimeline.durationMillis(hasBorder = true) in 1200..1500)
        assertTrue(CropBorderTimeline.durationMillis(hasBorder = false) in 1050..1450)

        val midTrace = CropBorderTimeline.evaluate(0.35f, hasBorder = true)
        assertTrue(midTrace.traceProgress in 0.1f..0.9f && midTrace.traceAlpha > 0.9f)
        assertFalse(midTrace.isBreaking)
        assertEquals(0f, midTrace.breakProgress, 0f)

        val midBreak = CropBorderTimeline.evaluate(0.72f, hasBorder = true)
        assertEquals(1f, midBreak.traceProgress, 1e-5f)
        assertTrue(midBreak.isBreaking && midBreak.breakProgress in 0.2f..0.8f)

        val endBorder = CropBorderTimeline.evaluate(1f, hasBorder = true)
        assertEquals(1f, endBorder.entryScale, 1e-5f)
        assertEquals(0f, endBorder.traceAlpha, 1e-5f)
        assertEquals(0f, endBorder.flash, 1e-5f)
        assertEquals(1f, endBorder.breakProgress, 1e-5f)
        assertTrue(endBorder.isBreaking)

        for (step in 0..20) {
            val state = CropBorderTimeline.evaluate(step / 20f, hasBorder = false)
            assertFalse(state.isBreaking)
            assertEquals(0f, state.breakProgress, 0f)
        }
        val endNoBorder = CropBorderTimeline.evaluate(1f, hasBorder = false)
        assertEquals(1f, endNoBorder.entryScale, 1e-5f)
        assertEquals(1f, endNoBorder.traceProgress, 1e-5f)
        assertEquals(0f, endNoBorder.traceAlpha, 1e-5f)
        assertFalse(endNoBorder.isBreaking)
    }

    private fun rectArea(rect: Rect): Float = rect.width * rect.height

    private fun triangleArea(v: List<Offset>): Float =
        abs((v[0].x * (v[1].y - v[2].y) + v[1].x * (v[2].y - v[0].y) + v[2].x * (v[0].y - v[1].y))) * 0.5f
}
