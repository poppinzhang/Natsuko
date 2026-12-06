package com.poppinzhang.natsuko.processing

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LacPersonModelTest {
    @Test
    fun bundledFp32ModelFindsSimplifiedTraditionalAndCompoundNames() {
        assertEquals(listOf(6..8), model.personRanges("请把包裹交给陈雨宁。"))
        assertEquals(listOf(0..1, 3..5), model.personRanges("張三與林芷晴一起簽收。"))
        assertEquals(listOf(0..3), model.personRanges("欧阳知夏签收了包裹。"))
        assertEquals(listOf(0..5), model.personRanges("约翰·史密斯来签收了。"))
    }

    @Test
    fun indicesIncludeInteriorOcrSpacesAndReferToOriginalUtf16() {
        val text = "📦请把包裹交给𠮷 小 明。"
        val range = model.personRanges(text).single()
        assertEquals(8..13, range)
        assertEquals("𠮷 小 明", text.substring(range))
        // Even when LAC groups an adjacent emoji into the same PER token, its glyph stays visible.
        assertEquals(listOf(2..6), model.personRanges("📦陈 雨 宁"))
    }

    @Test
    fun wideSpacesTabsAndLineBreaksSeparateNames() {
        for (gap in listOf("  ", "\t", "\r\n", "\u3000")) {
            val second = 5 + gap.length
            assertEquals(listOf(0..4, second..second + 4), model.personRanges("林 芷 晴${gap}张 予 安"))
        }
    }

    @Test
    fun leavesPlacesOrganizationsNumericFieldsAndLatinTextUnmarked() {
        for (line in listOf(
            "北京今天有雨，中山路开通了。", "一家人去中山大学。", "我来自云杉路18号。",
            "电话：000", "请联系 David Smith。", "请联系Alex王。", "奶茶不加冰", "", "  ",
        )) {
            assertTrue(model.personRanges(line).isEmpty())
        }
    }

    @Test
    fun lineLimitUsesOriginalUtf16LengthAndNeverReturnsATruncatedName() {
        val length = LacPersonModel.MAX_LINE_LENGTH
        val line = "一".repeat(length - 5) + "  林芷晴"
        assertEquals(length, line.length)
        assertTrue((length - 3 until length) in model.personRanges(line))
        assertTrue(model.personRanges("😀" + line.drop(1)).isEmpty())
    }

    @Test
    fun simultaneousCallsUseIndependentDecodingBuffers() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val work = List(12) { i ->
                Callable {
                    if (i % 2 == 0) model.personRanges("请把包裹交给陈雨宁。")
                    else model.personRanges("上海市浦东新区云杉路18号")
                }
            }
            pool.invokeAll(work).forEachIndexed { i, result ->
                assertEquals(if (i % 2 == 0) listOf(6..8) else emptyList(), result.get())
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun rejectsWrongTensorDimensionsBeforeAllocationAndClosesSuppliedStreams() {
        val header = ByteBuffer.allocate(13)
            .putInt(0x4c414331).putInt(Int.MAX_VALUE).putInt(48).put(0).array()
        var closed = 0
        fun input(bytes: ByteArray) = object : ByteArrayInputStream(bytes) {
            override fun close() { closed++ }
        }
        assertThrows(IOException::class.java) {
            LacPersonModel.load(input(header), input(byteArrayOf()), input(byteArrayOf()), input(byteArrayOf()))
        }
        assertEquals(4, closed)
    }

    @Test
    fun requiresExplicitPersonLabelsInTheBundledTagDictionary() {
        val tags = assets.resolve("tag.dic").readText().replace("PER-", "LOC-")
        assertThrows(IOException::class.java) {
            LacPersonModel.load(
                assets.resolve("lac-lite.f32.bin").inputStream(), assets.resolve("word.dic").inputStream(),
                assets.resolve("q2b.dic").inputStream(), tags.byteInputStream(),
            )
        }
    }

    private companion object {
        val assets = listOf(File("../third_party/lac/assets/lac"), File("third_party/lac/assets/lac"))
            .first(File::isDirectory)
        val model: LacPersonModel by lazy {
            LacPersonModel.load(
                assets.resolve("lac-lite.f32.bin").inputStream(), assets.resolve("word.dic").inputStream(),
                assets.resolve("q2b.dic").inputStream(), assets.resolve("tag.dic").inputStream(),
            )
        }
    }
}
