package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.RedactionCategory
import com.poppinzhang.natsuko.processing.PencilScribbleMath.Quadratic
import com.poppinzhang.natsuko.processing.PencilScribbleMath.Sweep
import com.poppinzhang.natsuko.processing.PencilScribbleMath.SweepLeg
import com.poppinzhang.natsuko.processing.RedactionPatternMath.BandAidMode
import com.poppinzhang.natsuko.processing.RedactionPatternMath.MarkerLayoutMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactionStyleRendererTest {
    private val registry = RedactionStyleRegistry
    private fun gray(value: Int) = 0xFF000000.toInt() or (value * 0x010101)

    private val pencilSizes = listOf(0.5f to 0.5f, 1f to 1f, 8f to 8f, 24f to 12f, 320f to 40f, 4000f to 80f,
        8192f to 1f, 460f to 64f, 180f to 180f, 72f to 260f, 440f to 240f, 48f to 240f, 40f to 800f,
        1f to 8192f, 2000f to 1200f)

    @Test
    fun pencilTilesAreRepeatableWithSparsePaperAndDistinctLeadPressures() {
        val math = PencilScribbleMath
        assertEquals(0xFFF2ECE0.toInt(), math.BACKGROUND_ARGB)
        assertEquals(96, math.TILE_SIZE)
        val generators = listOf(math::paperToothTile, math::graphiteSmudgeTile, math::graphiteMediumTile,
            math::graphiteDarkTile, math::graphiteDryTile)
        val (paper, smudge, medium, dark, dry) = generators.map { generate ->
            generate().also { pixels ->
                assertEquals(96 * 96, pixels.size)
                assertArrayEquals(pixels, generate())
                assertTrue(pixels.toSet().size > 8)
            }
        }
        fun transparent(pixels: IntArray) = pixels.count { it ushr 24 == 0 }
        fun meanAlpha(pixels: IntArray) = pixels.map { it ushr 24 }.average()
        fun luminance(pixels: IntArray) = pixels.map {
            0.2126 * (it ushr 16 and 255) + 0.7152 * (it ushr 8 and 255) + 0.0722 * (it and 255)
        }.average()
        assertTrue(transparent(paper) >= paper.size * 0.7)
        assertTrue(0x12B5A78E in paper)
        assertTrue(smudge.all { it ushr 24 in 4..34 })
        assertTrue(transparent(dark) > 0 && transparent(medium) > transparent(dark))
        assertTrue(transparent(dry) > transparent(medium))
        assertTrue(dark.any { (it ushr 24) > 245 && (it and 255) < 95 })
        // Adjacent rows cut across the single-pixel graphite drag striations.
        val jump = medium.indices.sumOf { i ->
            abs((medium[i] ushr 24) - (medium[(i + math.TILE_SIZE) % medium.size] ushr 24))
        }
        assertTrue(jump.toDouble() / medium.size > 30.0)
        assertTrue(meanAlpha(dark) > meanAlpha(medium) && meanAlpha(medium) > meanAlpha(smudge))
        assertTrue(luminance(dark) < luminance(medium) && luminance(medium) < luminance(smudge))
    }

    @Test
    fun pencilNoiseWrapsAtBothTileEdgesIncludingNegativeCoordinates() {
        for ((cellW, cellH) in listOf(16 to 16, 4 to 4, 6 to 1, 2 to 2)) {
            for (u in -1..96) for (v in -1..96) {
                val noise = PencilScribbleMath.periodicNoise(u, v, cellW, cellH, 37)
                assertTrue(noise in 0f..1f)
                assertEquals(noise, PencilScribbleMath.periodicNoise(u - 96, v, cellW, cellH, 37), 0f)
                assertEquals(noise, PencilScribbleMath.periodicNoise(u, v + 96, cellW, cellH, 37), 0f)
                val hash = PencilScribbleMath.hashFloat(u, v, 37)
                assertTrue(hash >= 0f && hash < 1f)
            }
        }
    }

    private data class PencilStroke(
        val curve: List<Pair<Float, Float>>, val hook: List<Pair<Float, Float>>, val connected: Boolean,
        val width: Float, val alpha: Float,
    )

    /** Snapshot exactly the cubic commands consumed by both Android drawing paths. */
    private fun SweepLeg.snapshot(): PencilStroke {
        val startPoint = start.x to start.y
        val commands = buildList {
            forEachCubic { x1, y1, x2, y2, x3, y3 ->
                add(x1 to y1)
                add(x2 to y2)
                add(x3 to y3)
            }
        }
        return PencilStroke(listOf(startPoint) + commands.takeLast(9), commands.dropLast(9), connected, width, alpha)
    }

    private fun pencilStrokes(w: Float, h: Float, pass: Sweep) =
        buildList {
            PencilScribbleMath.buildSweepLegs(w, h, PencilScribbleMath.metrics(w, h), pass, SweepLeg()) { _, leg ->
                add(leg.snapshot())
            }
        }

    @Test
    fun pencilMetricsKeepThinLinesAndBoundPassCounts() {
        for ((w, h) in pencilSizes) {
            val m = PencilScribbleMath.metrics(w, h)
            assertTrue(m.strokeWidth in 0.5f..maxOf(w * 0.12f, 0.5f))
            assertTrue(m.primaryLegsRaw in 4f..42f && m.secondaryLegsRaw in 3.2f..34f)
            assertTrue(m.heavyLegsRaw in 2.5f..22f && m.smudgeLegsRaw in 2f..10f)
            assertTrue(m.strayCountRaw in 5f..12f)
        }
        val square = PencilScribbleMath.metrics(180f, 180f)
        assertEquals(2.8731f, square.strokeWidth, 0.001f)
        assertEquals(21.13f, square.primaryLegsRaw, 0.01f)
        val tall = PencilScribbleMath.metrics(40f, 800f)
        assertEquals(42f, tall.primaryLegsRaw, 0f)
        assertEquals(34f, tall.secondaryLegsRaw, 0f)
        assertEquals(22f, tall.heavyLegsRaw, 0f)
        assertEquals(10f, tall.smudgeLegsRaw, 0f)
    }

    @Test
    fun pencilSweepsReverseAtASharedVertexWithOnlyTinyOptionalHooks() {
        for ((w, h) in pencilSizes) {
            val metrics = PencilScribbleMath.metrics(w, h)
            for (pass in Sweep.entries) {
                val legs = pencilStrokes(w, h, pass)
                assertEquals(legs, pencilStrokes(w, h, pass))
                val count = pass.legs(metrics)
                val pitch = (pass.bottom - pass.top) * h / count
                assertEquals(ceil(count).toInt(), legs.size)
                val width = pass.width(metrics.strokeWidth, h)
                val xLimit = if (pass == Sweep.SMUDGE) 0.36f * w else w / 2
                val yLimit = if (pass == Sweep.SMUDGE) 0.32f * h else h / 2
                legs.forEachIndexed { i, leg ->
                    val start = leg.curve.first()
                    val end = leg.curve.last()
                    val dx = abs(end.first - start.first)
                    val dy = abs(end.second - start.second)
                    assertTrue(start.first * end.first < 0f)
                    assertTrue(dx > dy && dy <= minOf(dx * 0.42f, h * 0.18f) + 0.0001f)
                    assertTrue(leg.width in width * 0.76f..width * 1.22f)
                    val fade = PencilScribbleMath.legFade(i, count)
                    assertTrue(leg.alpha in 0.72f * fade..fade)
                    for ((x, y) in leg.curve + leg.hook) {
                        assertTrue("$pass leg $i point ($x,$y) outside core at ${w}x$h",
                            abs(x) <= xLimit + 0.0001f && abs(y) <= yLimit + 0.0001f)
                    }
                    for (join in listOf(3, 6)) {
                        val (x, y) = leg.curve[join]
                        val (ax, ay) = leg.curve[join - 1]
                        val (bx, by) = leg.curve[join + 1]
                        assertEquals(x - ax, bx - x, 0.0003f)
                        assertEquals(y - ay, by - y, 0.0003f)
                    }
                    if (leg.connected) {
                        assertEquals(legs[i - 1].curve.last(), start)
                    } else {
                        assertTrue(i == 0 || pass.penLiftRate > 0f && legs[i - 1].curve.last() != start)
                        assertTrue(leg.hook.isEmpty())
                    }
                    if (leg.hook.isNotEmpty()) {
                        assertEquals(3, leg.hook.size)
                        assertEquals(start, leg.hook.last())
                        for ((x, y) in leg.hook.take(2)) {
                            assertTrue(abs(x) > abs(start.first))
                            assertTrue(abs(x - start.first) <= minOf(w * 0.025f, pitch * 0.45f) + 0.0001f)
                            assertTrue(abs(y - start.second) <= pitch * 0.15f + 0.0001f)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun pencilLeavesRaggedMarginsWithScrubBacksAndDetachedBursts() {
        for (pass in listOf(Sweep.PRIMARY, Sweep.SECONDARY, Sweep.HEAVY)) {
            val w = 440f
            val legs = pencilStrokes(w, 240f, pass)
            val turns = legs.flatMap { listOf(it.curve.first().first / w, it.curve.last().first / w) }
            for (side in listOf(-1f, 1f)) {
                val reaches = turns.map { it * side }.filter { it > 0f }
                assertTrue(reaches.all { it in 0.2199f..0.4901f })
                assertTrue("$pass side $side", reaches.max() - reaches.min() > 0.11f)
            }
            assertTrue(legs.any { it.curve.last().second < it.curve.first().second })
            assertTrue(legs.any { it.connected && it.hook.isNotEmpty() })
            assertTrue(legs.any { it.connected && it.hook.isEmpty() })
            assertEquals(pass != Sweep.PRIMARY, legs.drop(1).any { !it.connected })
        }
    }

    @Test
    fun swatchUsesAcuteReversalsAndLiftsTheCounterPassInTheMiddle() {
        for ((pass, count) in listOf(Sweep.SMUDGE to 3, Sweep.PRIMARY to 7, Sweep.SECONDARY to 5, Sweep.HEAVY to 4)) {
            val legs = buildList {
                PencilScribbleMath.buildSwatchLegs(pass, SweepLeg()) { add(it.snapshot()) }
            }
            assertEquals(count, legs.size)
            for ((i, leg) in legs.withIndex()) {
                val (x, y) = leg.curve.first()
                val (endX, endY) = leg.curve.last()
                assertTrue(x * endX < 0f && abs(endX - x) > abs(endY - y))
                val lifted = i == 0 || pass == Sweep.SECONDARY && i == 3
                assertEquals(!lifted, leg.connected)
                if (i > 0) assertEquals(!lifted, legs[i - 1].curve.last() == leg.curve.first())
                if (leg.hook.isNotEmpty()) {
                    assertEquals(leg.curve.first(), leg.hook.last())
                    for ((cx, cy) in leg.hook) {
                        assertTrue(abs(cx - x) <= 0.025f && abs(cy - y) < 0.01f)
                    }
                }
            }
            assertEquals(if (pass == Sweep.PRIMARY) 1 else 0, legs.count { it.hook.isNotEmpty() })
            if (pass == Sweep.HEAVY) assertTrue(legs.any { it.curve.last().second < it.curve.first().second })
        }
    }

    private fun assertPencilDragContinuity(before: List<PencilStroke>, after: List<PencilStroke>) {
        for ((old, new) in before.zip(after)) {
            assertEquals(old.connected, new.connected)
            assertEquals(old.hook.size, new.hook.size)
            for ((a, b) in (old.curve + old.hook).zip(new.curve + new.hook)) {
                assertEquals(a.first, b.first, 1f)
                assertEquals(a.second, b.second, 1f)
            }
            assertEquals(old.width, new.width, 0.25f)
            assertEquals(old.alpha, new.alpha, 0.15f)
        }
        if (after.size > before.size) assertTrue(after.last().alpha < 0.04f)
    }

    @Test
    fun subpixelDragsPreserveExistingTurnsAndFadeEachNewLeg() {
        for ((w, h) in pencilSizes) for (pass in Sweep.entries) {
            val start = pencilStrokes(w, h, pass)
            assertPencilDragContinuity(start, pencilStrokes(w + 0.125f, h, pass))
            assertPencilDragContinuity(start, pencilStrokes(w, h + 0.125f, pass))
        }
        assertEquals(1f, PencilScribbleMath.legFade(2, 3f), 0f)
        for (pass in Sweep.entries) {
            // Straddle a real count transition during a vertical drag for this particular pass.
            val w = 320f
            val threshold = 7
            var low = 2f
            var high = 320f
            repeat(20) {
                val mid = (low + high) * 0.5f
                if (pass.legs(PencilScribbleMath.metrics(w, mid)) > threshold) high = mid else low = mid
            }
            val before = pencilStrokes(w, low - 0.05f, pass)
            val after = pencilStrokes(w, high + 0.05f, pass)
            assertEquals(threshold, before.size)
            assertEquals(threshold + 1, after.size)
            assertTrue(before.last().alpha > 0.71f)
            assertTrue(after.last().alpha > 0f && after.last().alpha < 0.001f)
            if (pass.penLiftRate == 0f) assertTrue(after.last().connected)
            assertPencilDragContinuity(before, after)
        }
    }

    @Test
    fun pencilFlicksAndTheirTaperedCoresFollowTheSameBoundedQuadratic() {
        fun pointAt(curve: Quadratic, t: Float): Pair<Float, Float> {
            val s = 1f - t
            return (s * s * curve.start.x + 2f * s * t * curve.control.x + t * t * curve.end.x) to
                (s * s * curve.start.y + 2f * s * t * curve.control.y + t * t * curve.end.y)
        }
        for ((w, h) in pencilSizes) {
            val metrics = PencilScribbleMath.metrics(w, h)
            val flick = Quadratic()
            val core = Quadratic()
            for (k in 0 until ceil(metrics.strayCountRaw).toInt()) {
                PencilScribbleMath.strayFlick(w, h, k, metrics.strokeWidth, flick)
                val length = (flick.end.x - flick.start.x) / w
                assertTrue(if (k % 3 == 2) length in 0.22f..0.55f else length in 0.38f..0.86f)
                assertTrue(abs(flick.end.y - flick.start.y) <= 0.105f * length * w + 0.0001f)
                flick.subcurve(0.16f, 0.84f, core)
                for (curve in listOf(flick, core)) {
                    for (p in listOf(curve.start, curve.control, curve.end)) {
                        assertTrue(p.x in -w / 2..w / 2 && p.y in -h / 2..h / 2)
                    }
                }
                assertTrue(flick.start.x < core.start.x && core.end.x < flick.end.x)
                for (step in 0..10) {
                    val t = step / 10f
                    val expected = pointAt(flick, 0.16f + 0.68f * t)
                    val actual = pointAt(core, t)
                    assertEquals(expected.first, actual.first, maxOf(0.0005f, w * 1e-6f))
                    assertEquals(expected.second, actual.second, maxOf(0.0005f, h * 1e-6f))
                }
            }
        }
    }

    @Test
    fun registryPreservesStableIdsOrderColorsAndCategoryDefaults() {
        val expected = mapOf(
            RedactionCategory.SOLID to listOf("solid_black", "solid_white", "solid_red", "solid_blue", "solid_yellow"),
            RedactionCategory.BLUR to listOf("blur_light", "blur_medium", "blur_heavy", "blur_mosaic"),
            RedactionCategory.CUTE to listOf(
                "cute_blue_dots", "cute_pink_dots", "cute_cream_hearts", "cute_cream_bandaid",
                "cute_marker_scribble", "cute_pencil_scribble",
            ),
        )
        assertEquals(expected.keys, RedactionCategory.entries.toSet())
        for ((category, ids) in expected) {
            val presets = registry.presetsFor(category)
            assertEquals(ids, presets.map { it.id })
            assertTrue(presets.all { it.category == category })
            assertTrue(presets.all { it.usesSourcePixels == (category == RedactionCategory.BLUR) })
        }
        assertEquals(expected.values.flatten(), registry.all.map { it.id })
        assertEquals(registry.all.size, registry.all.distinctBy { it.id }.size)
        registry.all.forEach { assertSame(it, registry.findById(it.id)) }
        assertNull(registry.findById("unknown"))
        assertSame(registry.solidStyles.first(), registry.defaultStyle)
        assertSame(registry.defaultStyle, registry.defaultFor(RedactionCategory.SOLID))
        assertEquals("blur_medium", registry.defaultFor(RedactionCategory.BLUR).id)
        assertEquals("cute_blue_dots", registry.defaultFor(RedactionCategory.CUTE).id)
        assertEquals(
            listOf(0xFF000000, 0xFFFFFFFF, 0xFFE53935, 0xFF1E88E5, 0xFFFDD835).map { it.toInt() },
            registry.solidStyles.map { it.argb },
        )
        assertEquals(listOf(
            R.string.redaction_review_style_blur_light_description, R.string.redaction_review_style_blur_medium_description,
            R.string.redaction_review_style_blur_heavy_description, R.string.redaction_review_style_blur_mosaic,
        ), registry.blurStyles.map { it.accessibilityLabelRes })
    }

    @Test
    fun filtersPreserveUniformOpaqueAndTranslucentImagesIncludingSinglePixelStrips() {
        for ((color, alpha) in listOf(0xFF3773AD.toInt() to false, 0x473773AD to true, 0 to true)) {
            for ((w, h) in listOf(1 to 1, 1 to 16, 9 to 1, 7 to 4)) {
                val original = IntArray(w * h) { color }
                val blurred = original.clone()
                RedactionBlurMath.boxBlur3Pass(blurred, w, h, 128, alpha)
                assertArrayEquals(original, blurred)
                val mosaic = original.clone()
                RedactionBlurMath.mosaic(mosaic, w, h, 3, alpha)
                assertArrayEquals(original, mosaic)
            }
        }
    }

    @Test
    fun threeHorizontalAndVerticalPassesMatchDirectClampedEdgeSampling() {
        val w = 5
        val h = 3
        val original = IntArray(w * h) { gray((it * 83 + 19) % 256) }
        for (radius in listOf(1, 2, 9)) {
            var expected = original.clone()
            val count = 2 * radius + 1
            repeat(3) {
                for (horizontal in listOf(true, false)) {
                    expected = IntArray(w * h) { i ->
                        val x = i % w
                        val y = i / w
                        val sum = (-radius..radius).sumOf { offset ->
                            val sx = if (horizontal) (x + offset).coerceIn(0, w - 1) else x
                            val sy = if (horizontal) y else (y + offset).coerceIn(0, h - 1)
                            expected[sy * w + sx] and 255
                        }
                        gray((sum + count / 2) / count)
                    }
                }
            }
            val actual = original.clone()
            RedactionBlurMath.boxBlur3Pass(actual, w, h, radius, false)
            assertArrayEquals(expected, actual)
        }
    }

    @Test
    fun calibratedLightMediumAndHeavyBlursIncreasinglySpreadASharpEdge() {
        val w = 97
        val h = 33
        val mid = w / 2
        val profiles = listOf(BlurPreset.LIGHT, BlurPreset.MEDIUM, BlurPreset.HEAVY).map { preset ->
            val edge = IntArray(w * h) { if (it % w < mid) gray(0) else gray(255) }
            RedactionBlurMath.boxBlur3Pass(edge, w, h, preset.strength(w, h), false)
            edge.take(w).map { it and 255 }
        }
        for (profile in profiles) {
            assertEquals(0, profile.first())
            assertEquals(255, profile.last())
            assertTrue(profile[mid - 1] in 1..127)
            assertTrue(profile.zipWithNext().all { (left, right) -> left <= right })
        }
        for ((narrow, broad) in profiles.zipWithNext()) {
            assertTrue(broad.count { it in 1..254 } > narrow.count { it in 1..254 })
            assertTrue(broad[mid - 5] > narrow[mid - 5])
        }
    }

    @Test
    fun transparentSamplesChangeAlphaWithoutDarkeningRedOrAddingHiddenRgb() {
        for (transparent in listOf(0, 0x0000FFFF)) {
            val pixels = IntArray(32) { if (it < 16) 0xFFFF0000.toInt() else transparent }
            RedactionBlurMath.boxBlur3Pass(pixels, 32, 1, 3, true)
            assertTrue(pixels.any { (it ushr 24) in 1..254 })
            for (pixel in pixels) {
                if (pixel ushr 24 == 0) assertEquals(0, pixel) else assertEquals(0xFF0000, pixel and 0xFFFFFF)
            }
            val mosaic = intArrayOf(0xFFFF0000.toInt(), transparent, 0x400000FF)
            RedactionBlurMath.mosaic(mosaic, 3, 1, 3, true)
            assertArrayEquals(IntArray(3) { 0x6ACC0033 }, mosaic) // A=319/3, R=255²/319, B=64×255/319
        }
    }

    @Test
    fun mosaicAveragesEachCellAndItsPartialRightBottomAndCornerCellsExactly() {
        val pixels = IntArray(5 * 3) { gray(it) }
        RedactionBlurMath.mosaic(pixels, 5, 3, 2, false)
        assertArrayEquals(
            intArrayOf(3, 3, 5, 5, 7, 3, 3, 5, 5, 7, 11, 11, 13, 13, 14).map(::gray).toIntArray(),
            pixels,
        )
    }

    @Test
    fun adaptiveStrengthsUseTheShortSideAndApplyEachPresetsOwnLimits() {
        fun strengths(w: Int, h: Int) = BlurPreset.entries.map { it.strength(w, h) }
        assertEquals(listOf(3, 7, 14, 1), strengths(1, 1))
        assertEquals(listOf(3, 7, 14, 4), strengths(4, 4))
        assertEquals(listOf(3, 7, 14, 10), strengths(300, 48))
        assertEquals(strengths(300, 48), strengths(48, 300))
        assertEquals(listOf(7, 14, 26, 18), strengths(120, 120))
        assertEquals(listOf(36, 72, 128, 48), strengths(2000, 2000))
        assertEquals(listOf(2, 4, 8, 8), BlurPreset.entries.map { it.swatchStrength })
    }

    @Test
    fun downsamplingKeepsSmallRoisAndHonorsThePreviewCapEvenForNarrowStrips() {
        fun scale(preset: BlurPreset, w: Int, h: Int, cap: Int? = null) =
            preset.workingScale(w, h, preset.strength(w, h), cap)
        assertEquals(1f, scale(BlurPreset.HEAVY, 4, 4), 0f)
        assertEquals(1f, scale(BlurPreset.LIGHT, 300, 48), 0f)
        assertEquals(1f / 8f, scale(BlurPreset.HEAVY, 2000, 2000), 0f)
        assertEquals(1f, scale(BlurPreset.MOSAIC, 2000, 2000), 0f)
        for (preset in BlurPreset.entries) {
            for ((w, h) in listOf(8192 to 1, 201 to 201, 4 to 300, 1 to 1)) {
                for (cap in listOf(1, 64, 256)) {
                    val ratio = scale(preset, w, h, cap)
                    assertTrue((w * ratio).roundToInt().coerceAtLeast(1) in 1..cap)
                    assertTrue((h * ratio).roundToInt().coerceAtLeast(1) in 1..cap)
                }
            }
        }
    }

    @Test
    fun swatchMotifHasFourColorQuadrantsAndAFivePixelDiagonal() {
        val pixels = RedactionBlurMath.swatchMotif()
        fun at(x: Int, y: Int) = pixels[y * 32 + x]
        assertEquals(32 * 32, pixels.size)
        assertEquals(0xFF7EC8E3.toInt(), at(0, 8))
        assertEquals(0xFFF6C85F.toInt(), at(31, 0))
        assertEquals(0xFFE87A90.toInt(), at(0, 31))
        assertEquals(0xFF3D405B.toInt(), at(31, 20))
        assertEquals((13..17).toList(), (0 until 32).filter { at(it, 15) == -1 })
        RedactionBlurMath.mosaic(pixels, 32, 32, BlurPreset.MOSAIC.swatchStrength, false)
        for (y in 0 until 32) for (x in 0 until 32) assertEquals(at(x / 8 * 8, y / 8 * 8), at(x, y))
    }

    @Test
    fun polkaDotsFollowASymmetricCenteredStaggeredLatticeAndSquareRootScaling() {
        val sizes = listOf(1f, 16f, 48f, 120f, 121f, 800f, 2000f)
        val pitches = sizes.map { short ->
            val lattice = RedactionPatternMath.dots(short * 4, short)
            assertEquals(lattice, RedactionPatternMath.dots(short, short * 4))
            assertEquals(lattice, RedactionPatternMath.dots(short, short))
            assertEquals((3.4f * sqrt(short)).coerceIn(12f, 140f), lattice.dx, 0.0001f)
            assertEquals(0.834f, lattice.dy / lattice.dx, 0.0001f)
            assertEquals(0.192f, lattice.symbolSize / lattice.dx, 0.0001f)
            lattice.dx
        }
        assertTrue(pitches.zipWithNext().all { (a, b) -> a <= b })
        val lattice = RedactionPatternMath.dots(120f, 120f)
        val points = mutableListOf<Pair<Float, Float>>()
        RedactionPatternMath.forEachCenter(120f, 120f, lattice, lattice.symbolSize) { x, y -> points += x to y }
        fun contains(x: Float, y: Float) = points.any { abs(it.first - x) < 0.001f && abs(it.second - y) < 0.001f }
        assertTrue(contains(0f, 0f))
        assertTrue(contains(lattice.dx, 0f))
        assertTrue(contains(lattice.dx / 2f, lattice.dy))
        assertFalse(contains(0f, lattice.dy))
        for ((x, y) in points) assertTrue(contains(-x, -y))
        assertEquals(0.42f * 32, RedactionPatternMath.dots(64f, 32f, swatch = true).dx, 0f)
        val hearts = RedactionPatternMath.hearts(120f, 120f)
        assertEquals(3.8f * sqrt(120f), hearts.dx, 0f)
        assertEquals(0.85f * hearts.dx, hearts.dy, 0f)
        assertEquals(0.42f * hearts.dx, hearts.symbolSize, 0f)
        val swatch = RedactionPatternMath.hearts(64f, 32f, swatch = true)
        assertEquals(0.48f * 32, swatch.dx, 0f)
        assertEquals(0.44f * swatch.dx, swatch.symbolSize, 0f)
    }

    @Test
    fun markerChoosesOrientationAndBandCountAtInclusiveThresholds() {
        fun check(w: Int, h: Int, mode: MarkerLayoutMode, bands: Int) {
            val plan = RedactionPatternMath.markerPlan(w.toFloat(), h.toFloat())
            assertEquals("layout at ${w}x$h", mode, plan.mode)
            assertEquals(mode == MarkerLayoutMode.VERTICAL_COLUMN, plan.rotated90)
            assertEquals((0 until bands).toList(), plan.bands.map { it.bandIndex })
        }
        check(145, 100, MarkerLayoutMode.SINGLE_HORIZONTAL, 1)
        check(144, 100, MarkerLayoutMode.MULTI_HORIZONTAL, 2)
        check(85, 100, MarkerLayoutMode.MULTI_HORIZONTAL, 2)
        check(84, 100, MarkerLayoutMode.MULTI_HORIZONTAL, 3)
        check(55, 100, MarkerLayoutMode.MULTI_HORIZONTAL, 3)
        check(54, 100, MarkerLayoutMode.VERTICAL_COLUMN, 1)
        check(1, 1, MarkerLayoutMode.SINGLE_HORIZONTAL, 1)
        check(8, 8, MarkerLayoutMode.SINGLE_HORIZONTAL, 1)
        check(8, 80, MarkerLayoutMode.VERTICAL_COLUMN, 1)
        check(12, 12, MarkerLayoutMode.MULTI_HORIZONTAL, 2)
    }

    @Test
    fun markerBandsHaveBoundedFiniteAlternatingStrokesAndPoolsOnlyAtReversals() {
        for ((w, h) in listOf(1 to 1, 8 to 8, 8 to 80, 300 to 48, 600 to 24, 160 to 160, 140 to 200, 48 to 300,
            8192 to 1024, 4000 to 4000, 8192 to 1, 1 to 8192)) {
            val plan = RedactionPatternMath.markerPlan(w.toFloat(), h.toFloat())
            assertEquals(plan, RedactionPatternMath.markerPlan(w.toFloat(), h.toFloat()))
            assertTrue(plan.bands.sumOf { it.strokes.size } <= 240)
            for (band in plan.bands) {
                assertTrue(band.nibWidth.isFinite() && band.nibWidth > 0f)
                assertTrue("stroke count at ${w}x$h", band.strokes.size in 3..180)
                for ((i, s) in band.strokes.withIndex()) {
                    val at = "${w}x$h band ${band.bandIndex}, stroke $i"
                    assertEquals(at, band.bandIndex, s.band)
                    assertEquals(at, i, s.index)
                    assertEquals(at, (i + s.band) % 2 == 0, s.isUp)
                    assertTrue(at, if (s.isUp) s.p3y < s.p0y else s.p3y > s.p0y)
                    assertTrue(at, listOf(s.p0x, s.p0y, s.p1x, s.p1y, s.p2x, s.p2y, s.p3x, s.p3y).all { it.isFinite() })
                    assertTrue(at, listOf(s.strokeWidth, s.alphaScale, s.dryAlphaScale).all { it.isFinite() && it > 0f })
                    assertEquals(at, 1f, hypot(s.nx, s.ny), 1e-5f)
                    assertEquals(at, i < band.strokes.lastIndex, s.hasTurnaroundPool)
                    if (s.hasTurnaroundPool) {
                        val dx = s.p3x - s.p0x
                        val dy = s.p3y - s.p0y
                        assertEquals(at, 0f, (dx * s.nx + dy * s.ny) / hypot(dx, dy), 1e-5f)
                    }
                }
            }
        }
        val strip = RedactionPatternMath.markerPlan(8192f, 1f).bands.single()
        assertEquals(strip, RedactionPatternMath.markerPlan(1f, 8192f).bands.single())
        assertEquals(180, strip.strokes.size)
        assertEquals(0.75f * 1.65f, strip.nibWidth, 0.0001f)
        assertEquals(8192f * 0.5f - 0.75f * 0.56f, strip.strokes.last().p3x, 0.001f)
    }

    @Test
    fun wideTextStripKeepsCloselySpacedBroadStrokesAllTheWayAcross() {
        val band = RedactionPatternMath.markerPlan(600f, 24f).bands.single()
        assertTrue(band.strokes.size >= 70)
        assertEquals(0.255f * 24f, band.nibWidth, 0.0001f)
        assertTrue(band.strokes.first().p0x < -290f)
        assertTrue(band.strokes.last().p3x > 290f)
        assertTrue(band.strokes.all { it.p3x - it.p0x <= band.nibWidth })
    }

    @Test
    fun markerTipsLeaveRoomAtOuterEdgesAndOverlapAtInteriorSeams() {
        for ((w, h) in listOf(300f to 48f, 600f to 24f, 160f to 160f, 140f to 200f, 48f to 300f)) {
            val plan = RedactionPatternMath.markerPlan(w, h)
            val height = if (plan.rotated90) w else h
            val count = plan.bands.size
            val bandH = height / (count - (count - 1) * 0.30f)
            for ((i, band) in plan.bands.withIndex()) {
                val cy = -height / 2f + bandH / 2f + i * 0.70f * bandH
                for (s in band.strokes) {
                    val radius = s.strokeWidth / 2f
                    if (i == 0) assertTrue("upper paper edge at ${w}x$h",
                        cy - minOf(s.p0y, s.p3y) + radius <= 0.52f * bandH)
                    if (i == count - 1) assertTrue("lower paper edge at ${w}x$h",
                        maxOf(s.p0y, s.p3y) - cy + radius <= 0.52f * bandH)
                }
            }
            for ((upper, lower) in plan.bands.zipWithNext()) {
                val crossings = upper.strokes.filter { !it.isUp }.count { valley ->
                    lower.strokes.any { peak ->
                        peak.isUp && hypot(valley.p3x - peak.p3x, valley.p3y - peak.p3y) <
                            (valley.strokeWidth + peak.strokeWidth) * 0.45f
                    }
                }
                assertTrue("rows ${upper.bandIndex} and ${lower.bandIndex} should interlock at ${w}x$h", crossings >= 2)
            }
        }
    }

    @Test
    fun markerVariesPeaksValleysAndStrideWithLighterUpstrokes() {
        val band = RedactionPatternMath.markerPlan(300f, 48f).bands.single()
        val strokes = band.strokes.dropLast(1)
        val up = strokes.filter { it.isUp }
        val down = strokes.filter { !it.isUp }
        for (direction in listOf(up, down)) {
            assertTrue(direction.map { it.p3y.roundToInt() }.distinct().size >= 3)
            assertTrue(direction.map { (it.p3x - it.p0x).roundToInt() }.distinct().size >= 3)
        }
        assertTrue(up.map { it.p3x - it.p0x }.average() > down.map { it.p3x - it.p0x }.average())
        assertTrue(up.map { it.strokeWidth }.average() < down.map { it.strokeWidth }.average())
        assertTrue(up.all { it.alphaScale < 1f && it.dryAlphaScale > 1f })
        assertTrue(down.all { it.alphaScale > 1f && it.dryAlphaScale < 1f })
    }

    @Test
    fun wideningAMarkerMaskKeepsEveryCompletedStrokeAnchoredToTheLeftEdge() {
        for ((w1, w2, h) in listOf(Triple(120f, 150f, 60f), Triple(540f, 600f, 24f),
            Triple(155f, 165f, 160f), Triple(135f, 145f, 200f))) {
            val narrow = RedactionPatternMath.markerPlan(w1, h)
            val wide = RedactionPatternMath.markerPlan(w2, h)
            assertEquals(narrow.bands.size, wide.bands.size)
            for ((first, second) in narrow.bands.zip(wide.bands)) {
                assertTrue(second.strokes.size >= first.strokes.size)
                for (a in first.strokes.dropLast(1)) {
                    val b = second.strokes[a.index]
                    for ((x1, x2) in listOf(a.p0x to b.p0x, a.p1x to b.p1x, a.p2x to b.p2x, a.p3x to b.p3x)) {
                        assertEquals(x1 + w1 * 0.5f, x2 + w2 * 0.5f, 0.0001f)
                    }
                    assertEquals(a.p0y, b.p0y, 0f)
                    assertEquals(a.p3y, b.p3y, 0f)
                    assertEquals(a.p1y, b.p1y, 0.0001f)
                    assertEquals(a.p2y, b.p2y, 0.0001f)
                    assertEquals(a.strokeWidth, b.strokeWidth, 0f)
                }
            }
        }
    }

    @Test
    fun trimmedMarkerStrokeFollowsTheSameCubicAndNormalAsItsCompletedStroke() {
        val fullWidth = 220f
        val full = RedactionPatternMath.markerPlan(fullWidth, 60f).bands.single().strokes
        var partials = 0
        for (w in 120..150) {
            val width = w.toFloat()
            val partial = RedactionPatternMath.markerPlan(width, 60f).bands.single().strokes.last()
            val whole = full[partial.index]
            val u = (partial.p1y - partial.p0y) / (whole.p1y - whole.p0y)
            if (u >= 0.9999f) continue
            partials++
            assertTrue(u in 0.1499f..1f)
            assertEquals(whole.nx, partial.nx, 1e-5f)
            assertEquals(whole.ny, partial.ny, 1e-5f)
            fun sample(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
                val v = 1f - t
                return v * v * v * a + 3f * v * v * t * b + 3f * v * t * t * c + t * t * t * d
            }
            for (t in listOf(0.25f, 0.5f, 0.75f, 1f)) {
                assertEquals(sample(whole.p0x, whole.p1x, whole.p2x, whole.p3x, t * u) + fullWidth / 2,
                    sample(partial.p0x, partial.p1x, partial.p2x, partial.p3x, t) + width / 2, 0.0001f)
                assertEquals(sample(whole.p0y, whole.p1y, whole.p2y, whole.p3y, t * u),
                    sample(partial.p0y, partial.p1y, partial.p2y, partial.p3y, t), 0.0001f)
            }
        }
        assertTrue("Expected multiple partial strokes while dragging", partials > 10)
    }

    @Test
    fun markerSwatchUsesNineAlternatingCuratedStrokesInsideThePaperMargins() {
        val x = listOf(-0.39f, -0.29f, -0.24f, -0.10f, -0.05f, 0.08f, 0.14f, 0.26f, 0.30f, 0.39f)
        val y = listOf(0.22f, -0.26f, 0.27f, -0.32f, 0.23f, -0.29f, 0.28f, -0.24f, 0.25f, -0.16f)
        for ((w, h) in listOf(54f to 38f, 64f to 32f, 32f to 64f, 1f to 1f)) {
            val plan = RedactionPatternMath.markerPlan(w, h, swatch = true)
            assertEquals(MarkerLayoutMode.SINGLE_HORIZONTAL, plan.mode)
            assertFalse(plan.rotated90)
            val band = plan.bands.single()
            assertEquals(9, band.strokes.size)
            assertEquals(maxOf(1f, 0.205f * h), band.nibWidth, 0f)
            for ((i, s) in band.strokes.withIndex()) {
                val up = i % 2 == 0
                assertEquals(up, s.isUp)
                assertEquals(up, s.p3y < s.p0y)
                assertEquals(x[i] * w, s.p0x, 0f)
                assertEquals(y[i] * h, s.p0y, 0f)
                assertEquals(x[i + 1] * w, s.p3x, 0f)
                assertEquals(y[i + 1] * h, s.p3y, 0f)
                assertTrue(maxOf(abs(s.p0x), abs(s.p3x)) <= 0.42f * w)
                assertTrue(maxOf(abs(s.p0y), abs(s.p3y)) <= 0.36f * h)
                assertEquals(band.nibWidth * if (up) 0.92f else 1.07f, s.strokeWidth, 0f)
                assertEquals(if (up) 0.94f else 1.05f, s.alphaScale, 0f)
                assertEquals(if (up) 1.15f else 0.55f, s.dryAlphaScale, 0f)
                assertEquals(i < 8, s.hasTurnaroundPool)
            }
        }
    }

    @Test
    fun markerTextureKeepsDrySkipsShortAndOnTheFlanksOfThreeWetGrooves() {
        val stroke = RedactionPatternMath.MarkerStrokeBuffer().apply { strokeWidth = 1f }
        for (i in 0 until 180) {
            stroke.index = i
            val wet = mutableListOf<Float>()
            RedactionPatternMath.wetMarkerFibers(0, stroke) { start, end, d0, d1 ->
                assertTrue(start > 0f && end < 1f && end - start > 0.65f)
                assertTrue(abs(d0 - d1) < 0.04f)
                wet += d0
            }
            assertEquals(3, wet.size)
            assertTrue(wet[0] < -0.20f && abs(wet[1]) < 0.07f && wet[2] > 0.20f)
            for (swatch in listOf(false, true)) {
                val starts = mutableListOf<Float>()
                RedactionPatternMath.dryMarkerFibers(0, stroke, swatch) { start, end, offset ->
                    assertTrue(start > 0f && end < 1f && end - start in 0.20f..0.33f)
                    assertTrue(abs(offset) in 0.18f..0.38f)
                    starts += start
                }
                assertEquals(if (swatch) 2 else 3, starts.size)
                assertEquals(starts.sorted(), starts)
            }
        }
    }

    @Test
    fun markerDwellIsStrongerAtAReversalAndVariesBetweenOtherwiseIdenticalTurns() {
        val incoming = RedactionPatternMath.MarkerStrokeBuffer().apply { nx = 1f }
        val next = RedactionPatternMath.MarkerStrokeBuffer()
        val reversals = mutableSetOf<Float>()
        for (i in 0 until 9) {
            incoming.index = i
            next.nx = 0f
            next.ny = 1f
            val wide = RedactionPatternMath.markerTurnSharpness(0, incoming, next)
            next.nx = -1f
            next.ny = 0f
            val tight = RedactionPatternMath.markerTurnSharpness(0, incoming, next)
            assertTrue(wide in 0f..1f && tight in 0f..1f && tight > wide)
            assertEquals(tight, RedactionPatternMath.markerTurnSharpness(0, incoming, next), 0f)
            reversals += tight
        }
        assertTrue(reversals.size > 1)
    }

    @Test
    fun bandAidChoosesOrientationAtTheInclusiveThresholdsAndKeepsItsPadInsideTheStrip() {
        fun layout(w: Float, h: Float) = RedactionPatternMath.bandAidLayout(w, h)
        assertEquals(BandAidMode.WIDE, layout(150f, 100f).mode)
        assertEquals(BandAidMode.CROSSED, layout(149.9f, 100f).mode)
        assertEquals(BandAidMode.TALL, layout(667f, 1000f).mode)
        assertEquals(BandAidMode.CROSSED, layout(668f, 1000f).mode)
        assertEquals(0.34f, layout(1f, 1f).thickness, 0f)
        assertEquals(1f, layout(1f, 1f).length, 0f)
        for ((w, h) in listOf(1f to 1f, 1.5f to 1f, 1f to 1.5f, 300f to 48f, 48f to 300f, 120f to 120f)) {
            val strip = layout(w, h)
            val detail = RedactionPatternMath.bandAidDetails(strip.length, strip.thickness)
            assertTrue(detail.padHeight > 0f && detail.padHeight < strip.thickness)
            assertTrue(detail.padWidth > 0f && detail.padWidth <= strip.length * 0.42f)
            assertTrue(detail.padRadius > 0f && detail.padRadius <= detail.padHeight * 0.35f)
            assertTrue(detail.dotRadius > 0f && detail.pitch > 0f)
            val wingStart = detail.padWidth / 2f + strip.thickness * 0.14f
            val wingEnd = strip.length / 2f - strip.thickness * 0.28f
            if (wingEnd <= wingStart) {
                assertEquals(0, detail.columns)
            } else {
                assertTrue(detail.columns > 0)
                val last = detail.firstX + (detail.columns - 1) * detail.pitch
                assertTrue(detail.firstX >= wingStart - 0.001f && last <= wingEnd + 0.001f)
                assertEquals(detail.firstX - wingStart, wingEnd - last, 0.001f)
            }
        }
    }
}
