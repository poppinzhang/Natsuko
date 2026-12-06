package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitivePersonDetectionTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun bundledOcrAndLacMapOnlyThePersonAcrossTileOverlap() = runBlocking {
        val page = Page()
        try {
            val result = SensitiveInfoDetector(app).detect(page.bitmap)
            assertFalse(result.incomplete)
            assertEquals("Expected one full name across the strip overlap: ${result.regions}",
                1, result.regions.count { it.contains(page.name) })
            assertTrue("Structured email lost: ${result.regions}", result.regions.any { it.contains(page.email) })
            assertTrue("Place, organization or control covered: ${result.regions}",
                result.regions.none { box -> page.publicText.any { Rect.intersects(box, it) } })
            assertEquals("Unexpected partial/duplicate candidate: ${result.regions}", 2, result.regions.size)
        } finally {
            page.bitmap.recycle()
        }
    }

    @Test
    fun failedModelLoadOrInferenceKeepsLaterStructuredEmailAndMarksTextIncomplete() = runBlocking {
        val page = Page()
        try {
            for (failLoading in listOf(true, false)) {
                var loads = 0
                var predictions = 0
                val detector = SensitiveInfoDetector(app) {
                    loads++
                    if (failLoading) throw IOException("Synthetic missing weights")
                    val predict: PersonRangeFinder = {
                        predictions++
                        throw IllegalStateException("Synthetic inference failure")
                    }
                    predict
                }
                val result = recognizeSensitiveRegions(page.bitmap, detector::detect) { VisualDetection(emptyList()) }
                assertTrue(result.textFailed)
                assertFalse(result.visualsFailed)
                assertEquals(1, loads)
                assertEquals(if (failLoading) 0 else 1, predictions)
                assertEquals(1, result.regions.size)
                assertTrue(result.regions.single().contains(page.email))
            }
        } finally {
            page.bitmap.recycle()
        }
    }

    @Test
    fun cancellationDuringInferencePropagatesBeforeVisualRecognition() {
        val page = Page()
        try {
            var ranVisuals = false
            val detector = SensitiveInfoDetector(app) { { throw CancellationException("Synthetic cancellation") } }
            assertThrows(CancellationException::class.java) {
                runBlocking {
                    recognizeSensitiveRegions(page.bitmap, detector::detect) {
                        ranVisuals = true
                        VisualDetection(emptyList())
                    }
                }
            }
            assertFalse(ranVisuals)
            assertFalse(page.bitmap.isRecycled)
        } finally {
            page.bitmap.recycle()
        }
    }

    @Test
    fun overlappingSpansKeepTheWholeNameAndRulesAndAdjacentSpansStaySeparate() {
        val bitmap = Bitmap.createBitmap(100, 30, Bitmap.Config.ARGB_8888)
        try {
            val text = "一二三四五六七八九"
            val symbols = text.indices.map { Rect(it * 10 + 2, 8, it * 10 + 8, 18) }
            val boxes = OcrPersonGeometry.candidates(text, symbols, bitmap,
                structured = listOf(0..1, 4..4, 6..8), people = listOf(1..3, 5..6))
            assertEquals(3, boxes.size)
            assertTrue(boxes[0].contains(symbols[0]) && boxes[0].contains(symbols[3]))
            assertTrue(boxes[1].contains(symbols[4]))
            assertTrue(boxes[2].contains(symbols[5]) && boxes[2].contains(symbols[8]))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun nameWithinChatNicknameProducesOneReviewBoxAndKeepsTheOuterInk() = runBlocking {
        val bitmap = Bitmap.createBitmap(360, 200, Bitmap.Config.ARGB_8888)
        try {
            val name = Rect(20, 50, 100, 81)
            val nearby = Rect(230, 55, 330, 78)
            val nickname = Rect(21, 50, 210, 80)
            val result = recognizeSensitiveRegions(bitmap, { TextDetection(listOf(name, nearby)) }) {
                VisualDetection(listOf(nickname))
            }
            assertEquals(setOf(Rect(20, 50, 210, 81), nearby), result.regions.toSet())
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun onlyEligibleCellsConsumeTheImageBudget() = runBlocking {
        var loads = 0
        var predictions = 0
        val names = OcrPersonNames(coroutineContext.job) {
            loads++
            val predict: PersonRangeFinder = { predictions++; emptyList() }
            predict
        }
        names.ranges("a".repeat(6000))
        assertFalse(names.incomplete)
        assertEquals(0, loads)
        val cell = "字".repeat(LacPersonModel.MAX_LINE_LENGTH)
        assertTrue(names.ranges(cell + "字").isEmpty())
        assertTrue(names.incomplete)
        repeat(8) { names.ranges(cell) }
        assertTrue(names.ranges("姓名").isEmpty())
        assertEquals(1, loads)
        assertEquals(8, predictions)
    }

    private class Page {
        val bitmap = Bitmap.createBitmap(1480, 1800, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 48f
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private val sentence = "今天张小明到上海开会"
        private val baseline = 1380
        val name = bounds("张小明", (60 + paint.measureText("今天")).toInt(), baseline)
        val publicText = listOf(
            draw("北京市", 60, 250), draw("苏州市人民政府", 60, 440),
            draw("确认提交", 1040, baseline), bounds("上海", (60 + paint.measureText("今天张小明到")).toInt(), baseline),
            bounds("天", (60 + paint.measureText("今")).toInt(), baseline),
            bounds("到", (60 + paint.measureText("今天张小明")).toInt(), baseline),
        )
        val email = draw("contact@example.org", 60, 1660)

        init { draw(sentence, 60, baseline) }

        private fun draw(text: String, x: Int, y: Int): Rect {
            canvas.drawText(text, x.toFloat(), y.toFloat(), paint)
            return bounds(text, x, y)
        }

        private fun bounds(text: String, x: Int, y: Int) = Rect().also {
            paint.getTextBounds(text, 0, text.length, it)
            it.offset(x, y)
        }
    }
}
