package com.poppinzhang.natsuko.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkOptionsTest {
    @Test
    fun defaultsDescribeATiledTranslucentWhiteVisibleWatermark() {
        val options = WatermarkOptions()
        assertEquals(WatermarkType.VISIBLE, options.type)
        assertEquals("", options.text)
        assertEquals(WatermarkPlacement.TILED, options.visible.placement)
        assertEquals(0xFFFFFFFF.toInt(), options.visible.color)
        assertEquals(35, options.visible.opacityPercent)
        assertEquals(5, options.visible.sizePercent)
        assertEquals(WatermarkOptions.DEFAULT_TILED_ROTATION, options.visible.rotationDegrees)
        assertEquals(-30, WatermarkOptions.DEFAULT_TILED_ROTATION)
        assertEquals(0, WatermarkOptions.DEFAULT_SINGLE_ROTATION)
        assertEquals(VisibleWatermarkSpacing.NORMAL, options.visible.spacing)
        assertEquals(InvisibleWatermarkStrength.MEDIUM, options.invisible.strength)
        assertFalse("An empty default must not be processable", options.isValid())
    }

    @Test
    fun defaultsLieWithinTheirConfigurableRanges() {
        val visible = VisibleWatermarkOptions()
        assertTrue(visible.opacityPercent in WatermarkOptions.MIN_OPACITY..WatermarkOptions.MAX_OPACITY)
        assertTrue(visible.sizePercent in WatermarkOptions.MIN_SIZE_PERCENT..WatermarkOptions.MAX_SIZE_PERCENT)
        assertTrue(visible.rotationDegrees in WatermarkOptions.MIN_ROTATION..WatermarkOptions.MAX_ROTATION)
        assertTrue(WatermarkOptions.DEFAULT_SINGLE_ROTATION in WatermarkOptions.MIN_ROTATION..WatermarkOptions.MAX_ROTATION)
    }

    @Test
    fun spacingAndStrengthAreOrderedFromLightestToStrongest() {
        assertEquals(
            listOf(0.75f, 1.0f, 1.35f),
            VisibleWatermarkSpacing.entries.map { it.factor },
        )
        assertEquals(
            listOf(16f, 24f, 36f),
            InvisibleWatermarkStrength.entries.map { it.margin },
        )
    }

    @Test
    fun blankOrWhitespaceTextIsInvalidForBothTypes() {
        for (type in WatermarkType.entries) {
            for (text in listOf("", " ", "\t", "\n", " \r\n \t ", "　")) {
                val options = WatermarkOptions(type = type, text = text)
                assertEquals("", options.trimmedText.trim())
                assertFalse("'$text' must be rejected for $type", options.isValid())
            }
        }
    }

    @Test
    fun surroundingWhitespaceIsTrimmedBeforeValidation() {
        val options = WatermarkOptions(text = "  \n Natsuko \t ")
        assertEquals("Natsuko", options.trimmedText)
        assertTrue(options.isValid())
        assertEquals(7, options.copy(type = WatermarkType.INVISIBLE).invisibleByteCount())
    }

    @Test
    fun visibleTextAllowsAtMostOneHundredCharacters() {
        val limit = WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH
        assertEquals(100, limit)
        assertTrue(WatermarkOptions(text = "a".repeat(limit)).isValid())
        assertTrue(WatermarkOptions(text = "  " + "水".repeat(limit) + "  ").isValid())
        assertFalse(WatermarkOptions(text = "a".repeat(limit + 1)).isValid())
        assertFalse(WatermarkOptions(text = "水".repeat(limit + 1)).isValid())
        // Each emoji is a surrogate pair, so 50 emoji reach the 100-character limit.
        assertTrue(WatermarkOptions(text = "🌸".repeat(50)).isValid())
        assertFalse(WatermarkOptions(text = "🌸".repeat(51)).isValid())
    }

    @Test
    fun invisibleTextCountsUtf8Bytes() {
        fun invisible(text: String) = WatermarkOptions(type = WatermarkType.INVISIBLE, text = text)

        assertEquals(64, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
        assertEquals(6, invisible("水印").invisibleByteCount())
        assertEquals(4, invisible("🌸").invisibleByteCount())
        assertEquals(2, invisible("é").invisibleByteCount())
        assertEquals(9, invisible("ナツ子").invisibleByteCount())
        assertEquals(6, invisible("수인").invisibleByteCount())
    }

    @Test
    fun invisibleTextAllowsAtMostSixtyFourUtf8Bytes() {
        fun valid(text: String) = WatermarkOptions(type = WatermarkType.INVISIBLE, text = text).isValid()

        assertTrue(valid("a"))
        assertTrue(valid("a".repeat(64)))
        assertFalse(valid("a".repeat(65)))
        // CJK characters use three bytes: 21 fit (63 bytes), 22 do not (66 bytes).
        assertTrue(valid("广".repeat(21)))
        assertFalse(valid("广".repeat(22)))
        assertTrue(valid("廣".repeat(21) + "a"))
        assertFalse(valid("廣".repeat(21) + "ab"))
        // Emoji use four bytes: 16 fit exactly, 17 do not.
        assertTrue(valid("📷".repeat(16)))
        assertFalse(valid("📷".repeat(17)))
        // A text accepted as visible can still be too long to hide.
        val visibleOnly = "透かし".repeat(8)
        assertTrue(WatermarkOptions(type = WatermarkType.VISIBLE, text = visibleOnly).isValid())
        assertFalse(valid(visibleOnly))
    }

    @Test
    fun extractionResultDefaultsToNoText() {
        assertEquals(null, InvisibleWatermarkExtractionResult(found = false).text)
        assertEquals("Natsuko", InvisibleWatermarkExtractionResult(found = true, text = "Natsuko").text)
    }
}
