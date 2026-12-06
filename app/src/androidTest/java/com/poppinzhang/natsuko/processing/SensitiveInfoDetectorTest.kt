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
    fun accountSettingsCoverCompleteMaskedValuesAndExcludeActionsAndOtherRows() = runBlocking {
        val bitmap = Bitmap.createBitmap(1040, 1800, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = 34f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            fun draw(text: String, x: Int, baseline: Int, color: Int): Rect {
                paint.color = color
                canvas.drawText(text, x.toFloat(), baseline.toFloat(), paint)
                return Rect().also {
                    paint.getTextBounds(text, 0, text.length, it)
                    it.offset(x, baseline)
                }
            }
            val muted = Color.rgb(112, 112, 112)
            val link = Color.rgb(38, 97, 193)
            val other = listOf(
                draw("订单号", 40, 700, Color.BLACK),
                draw("090****0364", 688, 700, muted),
                draw("电话", 40, 920, Color.BLACK),
                draw("邮箱", 40, 1140, Color.BLACK),
                draw("手机号码", 40, 1350, Color.BLACK),
                draw("绑定", 930, 1350, link),
                draw("应用版本", 40, 1540, Color.BLACK),
                draw("3.2.0", 880, 1540, muted),
                draw("账户状态", 40, 1680, Color.BLACK),
                draw("未绑定", 840, 1680, muted),
            )
            // Only the focused, labeled pass can accept this national prefix. The same
            // characters in the order-number row must remain visible.
            val labeledPhone = draw("090****0364", 688, 920, muted)
            val email = draw("sky*******042@sample.org", 420, 1140, muted)
            val phone = draw("137******08", 688, 1350, muted)
            val boxes = SensitiveInfoDetector(InstrumentationRegistry.getInstrumentation().targetContext).detect(bitmap).regions
            for (value in listOf(email, phone, labeledPhone)) {
                assertTrue("Missing complete value at $value, regions=$boxes", boxes.count { it.contains(value) } == 1)
            }
            assertTrue("Neighboring text covered: $boxes", boxes.none { box -> other.any { Rect.intersects(box, it) } })
            assertTrue("Unexpected or partial region: $boxes", boxes.size == 3)
        } finally {
            bitmap.recycle()
        }
    }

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
            val boxes = SensitiveInfoDetector(InstrumentationRegistry.getInstrumentation().targetContext).detect(bitmap).regions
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
            val regions = detector.detect(bitmap).regions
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
