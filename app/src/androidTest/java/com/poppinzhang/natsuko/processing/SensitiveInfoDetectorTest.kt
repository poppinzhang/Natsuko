package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveInfoDetectorTest {
    @Test
    fun bundledChineseModelMapsLabeledValuesBackToTheirPixels() = runBlocking {
        val bitmap = Bitmap.createBitmap(980, 480, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 48f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            val expected = listOf("姓名：" to "张小明", "收货地址：" to "春风路九号", "验证码：" to "537914")
                .mapIndexed { index, (label, value) ->
                    val baseline = 95 + index * 140
                    val x = 60f
                    canvas.drawText(label + value, x, baseline.toFloat(), paint)
                    Rect().also {
                        paint.getTextBounds(value, 0, value.length, it)
                        it.offset((x + paint.measureText(label)).toInt(), baseline)
                    }
                }
            val boxes = SensitiveInfoDetector(InstrumentationRegistry.getInstrumentation().targetContext).detect(bitmap)
            expected.forEach { value ->
                assertTrue("Missing labeled OCR region at $value, regions=$boxes", boxes.any { it.contains(value) })
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun bundledEngineFindsContactAndPaymentTextInOriginalImageCoordinates() = runBlocking {
        // Synthetic printed text in a wide image and across the strip overlap, rendered on-device.
        val bitmap = Bitmap.createBitmap(3000, 2180, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                textSize = 59f
                color = Color.BLACK
            }
            fun draw(text: String, x: Int, baseline: Int): Rect {
                canvas.drawText(text, x.toFloat(), baseline.toFloat(), paint)
                return Rect().also {
                    paint.getTextBounds(text, 0, text.length, it)
                    it.offset(x, baseline)
                }
            }
            val ordinary = draw("Sample invoice 2026-01-31", 80, 170)
            draw("手机", 80, 620)
            val phone = draw("13812345678", 340, 620)
            val citizenId = draw("11010519491231002X", 510, 1020)
            val email = draw("test@example.org", 190, 1730)
            val card = draw("4111 1111 1111 1111", 950, 2070)
            val detector = SensitiveInfoDetector(InstrumentationRegistry.getInstrumentation().targetContext)
            val regions = detector.detect(bitmap)
            for (expected in listOf(phone, citizenId, email, card)) {
                assertTrue("No OCR region covers synthetic text at $expected, regions=$regions", regions.any { it.contains(expected) })
            }
            assertTrue(regions.none { Rect.intersects(it, ordinary) })
            assertTrue(regions.all { Rect(0, 0, bitmap.width, bitmap.height).contains(it) && !it.isEmpty })
            assertTrue("Overlap yielded a duplicate email region", regions.count { Rect.intersects(it, email) } == 1)
        } finally {
            bitmap.recycle()
        }
    }
}
