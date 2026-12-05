package com.poppinzhang.natsuko.processing

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.PerspectiveTransform
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class SensitiveQrDetectorTest {
    @Test
    fun findsBothDistinctRotatedCodesWithTheSamePayload() = runBlocking {
        val scene = Scene()
        val code = code(version = 1)
        val first = floatArrayOf(128f, 65f, 237f, 128f, 174f, 237f, 65f, 174f)
        val second = floatArrayOf(540f, 230f, 414f, 230f, 414f, 104f, 540f, 104f)
        scene.draw(code, first)
        scene.draw(code, second)

        val boxes = findQrBounds(scene.source()).sortedBy { it.left }
        assertEquals(2, boxes.size)
        assertCoversSymbol(boxes[0], first)
        assertCoversSymbol(boxes[1], second)
        assertTrue(boxes[0].right < boxes[1].left)
    }

    @Test
    fun projectsTheAlignmentPointThroughTheFourthCornerOfAPerspectiveCode() = runBlocking {
        val scene = Scene()
        val code = code(version = 4)
        val quad = floatArrayOf(104f, 64f, 300f, 84f, 328f, 296f, 84f, 270f)
        scene.draw(code, quad)

        val box = findQrBounds(scene.source()).single()
        assertCoversSymbol(box, quad)
        // The actual boundary at (328,296) extends well beyond the affine corner at (280,290).
        // Check padding at the far edge too, where an alignment centre is several modules inset.
        assertTrue("right edge: ${box.right}", box.right in 349f..379f)
        assertTrue("bottom edge: ${box.bottom}", box.bottom in 318f..348f)
    }

    @Test
    fun blankAndThreeFinderPatternsWithoutAValidCodeReturnNoCandidates() = runBlocking {
        val scene = Scene()
        assertTrue(findQrBounds(scene.source()).isEmpty())
        val code = code(version = 1)
        // Keep all three real finder patterns while removing the format, timing and payload modules.
        for (y in 0 until code.height) {
            for (x in 0 until code.width) {
                val inFinder = (y < 7 && (x < 7 || x >= code.width - 7)) || (x < 7 && y >= code.height - 7)
                if (!inFinder) code.unset(x, y)
            }
        }
        scene.draw(code, floatArrayOf(60f, 60f, 186f, 60f, 186f, 186f, 60f, 186f))
        assertTrue(findQrBounds(scene.source()).isEmpty())
    }

    @Test(expected = QrFinderLimitReached::class)
    fun fortyNineIsolatedFindersReportAnIncompleteScan() = runBlocking {
        val scene = Scene()
        val symbol = code(version = 1)
        // Copy only the top-left 7 × 7 finder from a genuine symbol, at three pixels per module.
        for (row in 0 until 7) {
            for (col in 0 until 7) {
                for (y in 0 until 21) {
                    for (x in 0 until 21) {
                        if (symbol[x / 3, y / 3]) {
                            scene.gray[(20 + row * 44 + y) * scene.width + 20 + col * 44 + x] = 0
                        }
                    }
                }
            }
        }
        findQrBounds(scene.source())
        Unit
    }

    private fun assertCoversSymbol(bounds: VisualBounds, corners: FloatArray) {
        for (i in corners.indices step 2) {
            assertTrue("Corner (${corners[i]}, ${corners[i + 1]}) outside $bounds",
                corners[i] in bounds.left..bounds.right && corners[i + 1] in bounds.top..bounds.bottom)
        }
    }

    private fun code(version: Int) = QRCodeWriter().encode(
        "fixture", BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.QR_VERSION to version),
    )

    private class Scene {
        val width = 620
        val height = 360
        val gray = ByteArray(width * height) { 0xff.toByte() }
        fun source() = PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false)

        fun draw(modules: BitMatrix, quad: FloatArray) {
            val n = modules.width.toFloat()
            val toModule = PerspectiveTransform.quadrilateralToQuadrilateral(
                quad[0], quad[1], quad[2], quad[3], quad[4], quad[5], quad[6], quad[7],
                0f, 0f, n, 0f, n, n, 0f, n,
            )
            val point = FloatArray(2)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    point[0] = x + 0.5f
                    point[1] = y + 0.5f
                    toModule.transformPoints(point)
                    val u = floor(point[0]).toInt()
                    val v = floor(point[1]).toInt()
                    if (u in 0 until modules.width && v in 0 until modules.height && modules[u, v]) {
                        gray[y * width + x] = 0
                    }
                }
            }
        }
    }
}
