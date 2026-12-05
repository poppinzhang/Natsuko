package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveVisualDetectorTest {
    @Test
    fun coversFrontalFaceFromForeheadToChin() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val photo = assets.open("redaction/frontal-face.jpg").use { BitmapFactory.decodeStream(it)!! }
        try {
            val boxes = detectSensitiveVisuals(photo).regions
            assertTrue("Face should cover forehead, cheeks and chin: $boxes",
                boxes.any { it.contains(Rect(39, 52, 124, 151)) })
            assertTrue(boxes.all { Rect(0, 0, photo.width, photo.height).contains(it) })
            assertFalse(photo.isRecycled)
        } finally {
            photo.recycle()
        }
    }

    @Test
    fun qrBoxesUseOriginalCoordinatesAndClampAtTheImageEdge() = runBlocking {
        val bitmap = Bitmap.createBitmap(2401, 1103, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val code = code(version = 1)
            val unit = 10
            val right = bitmap.width - 1
            val left = right - code.width * unit
            val top = 490
            drawModules(canvas, code, left, top, unit)
            val generation = bitmap.generationId
            val symbol = Rect(left, top, right, top + code.height * unit)
            val boxes = detectSensitiveVisuals(bitmap).regions
            assertTrue("Expected a padded box covering $symbol at the right edge: $boxes",
                boxes.any { it.contains(symbol) && it.right == bitmap.width && it.left >= left - 60 })
            assertEquals(generation, bitmap.generationId)
            assertFalse(bitmap.isRecycled)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun findsBothAdjacentDenseCodesInTheLastOverlapOfTallAndWideScreenshots() = runBlocking {
        val code = code(version = 6)
        val unit = 2
        for ((width, height) in listOf(1080 to 8000, 8000 to 1080)) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
            try {
                bitmap.eraseColor(Color.WHITE)
                val canvas = Canvas(bitmap)
                // These 82 px symbols shrink to 13 px in the whole-image pass. Their padded
                // bounds overlap each other and each symbol appears in two full-resolution windows.
                val expected = (0..1).map { index ->
                    val across = 300 + index * (code.width * unit + 10)
                    val left = if (width < height) across else 6850
                    val top = if (width < height) 6850 else across
                    drawModules(canvas, code, left, top, unit)
                }
                val detected = detectSensitiveVisuals(bitmap)
                assertFalse(detected.incomplete)
                for (symbol in expected) {
                    val covering = detected.regions.filter { it.contains(symbol) }
                    assertEquals("Expected one box for $symbol in ${detected.regions}", 1, covering.size)
                    assertTrue(expected.filter { it != symbol }.none(covering.single()::contains))
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    @Test
    fun crowdedWindowKeepsFaceEarlierQrAndTextAndMarksVisualsIncomplete() = runBlocking {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val photo = assets.open("redaction/frontal-face.jpg").use { BitmapFactory.decodeStream(it)!! }
        val bitmap = Bitmap.createBitmap(520, 3800, Bitmap.Config.RGB_565)
        try {
            bitmap.eraseColor(Color.WHITE)
            val canvas = Canvas(bitmap)
            val code = code(version = 4)
            val expectedQr = drawModules(canvas, code, 50, 140, 3)
            val photoTop = 3330
            canvas.drawBitmap(photo, null, Rect(0, photoTop, photo.width, photoTop + photo.height), null)
            val expectedFace = Rect(54, photoTop + 63, 110, photoTop + 129)
            // This window has more than 48 real finder patterns, with no decodable payload.
            for (row in 0 until 7) {
                for (col in 0 until 8) {
                    drawModules(canvas, code, 220 + col * 36, 3200 + row * 36, 3, size = 7)
                }
            }
            val expectedText = Rect(8, 2300, 84, 2320)
            val result = recognizeSensitiveRegions(bitmap, detectText = { listOf(expectedText) })
            assertFalse(result.textFailed)
            assertTrue(result.visualsFailed)
            assertTrue(expectedText in result.regions)
            for (expected in listOf(expectedQr, expectedFace)) {
                assertTrue("Missing $expected in ${result.regions}", result.regions.any { it.contains(expected) })
            }
        } finally {
            photo.recycle()
            bitmap.recycle()
        }
    }

    private fun code(version: Int): BitMatrix = QRCodeWriter().encode(
        "fixture", BarcodeFormat.QR_CODE, 0, 0,
        mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.QR_VERSION to version),
    )

    private fun drawModules(canvas: Canvas, code: BitMatrix, left: Int, top: Int, unit: Int, size: Int = code.width): Rect {
        val black = Paint().apply { color = Color.BLACK }
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (code[x, y]) {
                    val l = left + x * unit
                    val t = top + y * unit
                    canvas.drawRect(l.toFloat(), t.toFloat(), (l + unit).toFloat(), (t + unit).toFloat(), black)
                }
            }
        }
        return Rect(left, top, left + size * unit, top + size * unit)
    }
}
