package com.poppinzhang.natsuko.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveRedactionGeometryTest {
    // A 200 × 100 px image in a 440 × 340 canvas with 20 px margins: 2 canvas px per image px.
    private fun viewport(zoom: Float = 1f, pan: Offset = Offset.Zero) =
        RedactionViewport(200, 100, 440f, 340f, 20f, zoom, pan)

    @Test
    fun wholeImageFitsInsideTheMarginsForWideAndTallCanvases() {
        assertEquals(Rect(20f, 70f, 420f, 270f), viewport().imageRect)
        assertEquals(Rect(20f, 270f, 220f, 370f), RedactionViewport(200, 100, 240f, 640f, 20f).imageRect)
        assertEquals(Rect(270f, 20f, 370f, 220f), RedactionViewport(100, 200, 640f, 240f, 20f).imageRect)
    }

    @Test
    fun canvasWithoutASizeIsNotReadyAndAcceptsNoInput() {
        val unmeasured = RedactionViewport(200, 100, 0f, 0f, 20f)
        assertFalse(unmeasured.isReady)
        assertNull(RedactionGeometry.maskFromDrag(unmeasured, Offset.Zero, Offset(300f, 300f), 16f))
        assertNull(RedactionGeometry.hitTest(unmeasured, listOf(IndexedValue(0, IntRect(0, 0, 200, 100))), Offset.Zero, 10f))
        assertTrue(viewport().isReady)
    }

    @Test
    fun masksAreDrawnOverTheSameImagePixelsAtEveryZoom() {
        val mask = IntRect(50, 25, 150, 75)
        assertEquals(Rect(120f, 120f, 320f, 220f), viewport().toCanvas(mask))
        assertEquals(Rect(20f, 70f, 420f, 270f), viewport(zoom = 2f).toCanvas(mask))
        assertEquals(Rect(120f, 120f, 520f, 320f), viewport(zoom = 2f, pan = Offset(100f, 50f)).toCanvas(mask))
    }

    @Test
    fun dragCoversEveryTouchedPixelInEitherDirection() {
        val expected = IntRect(50, 25, 150, 75)
        assertEquals(expected, RedactionGeometry.maskFromDrag(viewport(), Offset(121f, 121f), Offset(319f, 219f), 16f))
        assertEquals(expected, RedactionGeometry.maskFromDrag(viewport(), Offset(319f, 219f), Offset(121f, 121f), 16f))
        assertEquals(expected, RedactionGeometry.maskFromDrag(viewport(), Offset(121f, 219f), Offset(319f, 121f), 16f))
    }

    @Test
    fun dragLeavingTheImageIsCutOffAtItsEdges() {
        assertEquals(IntRect(0, 0, 200, 100), RedactionGeometry.maskFromDrag(viewport(), Offset.Zero, Offset(440f, 340f), 16f))
        assertEquals(IntRect(0, 15, 20, 30), RedactionGeometry.maskFromDrag(viewport(), Offset(5f, 100f), Offset(60f, 130f), 16f))
        assertEquals(IntRect(180, 85, 200, 100), RedactionGeometry.maskFromDrag(viewport(), Offset(380f, 240f), Offset(439f, 339f), 16f))
    }

    @Test
    fun accidentalDragsAndDragsOutsideTheImageAddNothing() {
        assertNull(RedactionGeometry.maskFromDrag(viewport(), Offset(100f, 100f), Offset(110f, 200f), 16f))
        assertNull(RedactionGeometry.maskFromDrag(viewport(), Offset(100f, 100f), Offset(300f, 105f), 16f))
        assertNull(RedactionGeometry.maskFromDrag(viewport(), Offset(0f, 0f), Offset(15f, 60f), 16f))
        // Only the part inside the image counts towards the minimum size.
        assertNull(RedactionGeometry.maskFromDrag(viewport(), Offset(0f, 100f), Offset(30f, 200f), 16f))
    }

    @Test
    fun dragWhileZoomedStillReportsImagePixels() {
        assertEquals(
            IntRect(50, 25, 150, 75),
            RedactionGeometry.maskFromDrag(viewport(zoom = 2f), Offset(21f, 71f), Offset(419f, 269f), 16f),
        )
        assertEquals(
            IntRect(25, 12, 125, 63),
            RedactionGeometry.maskFromDrag(viewport(zoom = 2f, pan = Offset(100f, 50f)), Offset(21f, 71f), Offset(419f, 269f), 16f),
        )
    }

    @Test
    fun zoomKeepsThePointUnderTheFingersInPlace() {
        val before = viewport()
        val focus = Offset(120f, 120f) // image pixel (50, 25)
        val pan = before.panForZoom(focus, 2f)
        assertEquals(Offset(100f, 50f), pan)
        val after = viewport(zoom = 2f, pan = pan)
        assertEquals(Offset(120f, 120f), after.toCanvas(IntRect(50, 25, 51, 26)).topLeft)
        // Moving both fingers while pinching moves the view with them.
        assertEquals(Offset(90f, 40f), before.panForZoom(focus, 2f, drag = Offset(-10f, -10f)))
    }

    @Test
    fun panStaysWithinTheImageAndResetsWhenTheImageFits() {
        assertOffset(Offset.Zero, viewport(pan = Offset(500f, -500f)).pan)
        assertOffset(Offset(200f, -50f), viewport(zoom = 2f, pan = Offset(1000f, -1000f)).pan)
        assertOffset(Offset(-200f, 50f), viewport(zoom = 2f).clampPan(Offset(-1000f, 1000f), 2f))
    }

    // Compares coordinates rather than bits, so a clamped -0.0 equals 0.0.
    private fun assertOffset(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, 0f)
        assertEquals(expected.y, actual.y, 0f)
    }

    @Test
    fun onlyRegionsCoveringImagePixelsCountAndKeepTheirCallerIndex() {
        val regions = listOf(
            IntRect(10, 10, 50, 40),
            IntRect(0, 0, 0, 0),
            IntRect(-20, -20, 30, 30),
            IntRect(300, 10, 400, 40),
            IntRect(50, 40, 10, 10),
            IntRect(150, 80, 400, 400),
        )
        assertEquals(
            listOf(
                IndexedValue(0, IntRect(10, 10, 50, 40)),
                IndexedValue(2, IntRect(0, 0, 30, 30)),
                IndexedValue(5, IntRect(150, 80, 200, 100)),
            ),
            RedactionGeometry.validMasks(regions, 200, 100),
        )
        assertTrue(RedactionGeometry.validMasks(regions.slice(listOf(1, 3, 4)), 200, 100).isEmpty())
        assertNull(RedactionGeometry.clamp(IntRect(0, 0, 10, 10), 0, 0))
    }

    @Test
    fun tapSelectsTheMaskUnderTheFingerPreferringTheSmallestThenTheNewest() {
        val large = IndexedValue(0, IntRect(0, 0, 100, 50)) // canvas (20, 70)–(220, 170)
        val nested = IndexedValue(1, IntRect(10, 10, 30, 20)) // canvas (40, 90)–(80, 110)
        val small = IndexedValue(2, IntRect(150, 60, 160, 70)) // canvas (320, 190)–(340, 210)
        val masks = listOf(large, nested, small)
        fun hit(x: Float, y: Float, candidates: List<IndexedValue<IntRect>> = masks) =
            RedactionGeometry.hitTest(viewport(), candidates, Offset(x, y), 10f)

        assertEquals(0, hit(180f, 150f))
        assertEquals(1, hit(60f, 100f))
        assertEquals(3, hit(60f, 100f, masks + IndexedValue(3, nested.value)))
        // A mask under the finger beats a closer-fitting one that is only nearby.
        assertEquals(0, hit(85f, 100f))
        // Small masks accept touches just outside their edge, but not farther away.
        assertEquals(2, hit(346f, 200f))
        assertEquals(2, hit(314f, 184f))
        assertNull(hit(360f, 200f))
        assertNull(hit(300f, 250f))
        assertNull(hit(60f, 100f, emptyList()))
    }
}
