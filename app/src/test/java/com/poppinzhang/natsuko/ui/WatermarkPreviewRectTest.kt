package com.poppinzhang.natsuko.ui

import androidx.compose.ui.unit.IntRect
import kotlin.math.abs
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatermarkPreviewRectTest {
    @Test
    fun emptyContainersAndImagesHaveNoRectangle() {
        assertNull(watermarkPreviewRect(0f, 300f, 100, 100))
        assertNull(watermarkPreviewRect(300f, 0.5f, 100, 100))
        assertNull(watermarkPreviewRect(300f, 300f, 0, 100))
        assertNull(watermarkPreviewRect(300f, 300f, 100, -1))
    }

    @Test
    fun matchingProportionsFillTheWholeContainer() {
        assertEquals(IntRect(0, 0, 400, 300), watermarkPreviewRect(400f, 300f, 4000, 3000))
    }

    @Test
    fun landscapeAndPortraitImagesAreCentredOnTheSpareAxis() {
        assertEquals(IntRect(0, 75, 300, 225), watermarkPreviewRect(300f, 300f, 2000, 1000))
        assertEquals(IntRect(75, 0, 225, 300), watermarkPreviewRect(300f, 300f, 1000, 2000))
    }

    @Test
    fun smallImagesAreEnlargedToFit() {
        assertEquals(IntRect(0, 50, 300, 150), watermarkPreviewRect(300f, 200f, 30, 10))
    }

    @Test
    fun extremeProportionsKeepAtLeastOnePixel() {
        assertEquals(IntRect(0, 150, 300, 151), watermarkPreviewRect(300f, 300f, 8192, 1))
        assertEquals(IntRect(150, 0, 151, 300), watermarkPreviewRect(300f, 300f, 1, 8192))
    }

    @Test
    fun fractionalContainersStayInsideOnWholePixels() {
        assertEquals(IntRect(51, 0, 251, 200), watermarkPreviewRect(301.6f, 200.4f, 100, 100))
        assertEquals(IntRect(0, 0, 300, 200), watermarkPreviewRect(300.6f, 200.7f, 3, 2))
    }

    @Test
    fun everyRectangleIsCentredInsideAndKeepsTheImageProportions() {
        val containers = listOf(1f to 1f, 37.5f to 211.25f, 320f to 240f, 411.4f to 300.9f, 1080f to 2400f)
        val images = listOf(1 to 1, 64 to 64, 4000 to 3000, 3000 to 4000, 8192 to 3, 7 to 8000, 1920 to 1080)
        for ((containerWidth, containerHeight) in containers) {
            for ((imageWidth, imageHeight) in images) {
                val label = "${containerWidth}x$containerHeight / ${imageWidth}x$imageHeight"
                val rect = checkNotNull(watermarkPreviewRect(containerWidth, containerHeight, imageWidth, imageHeight)) { label }
                assertTrue(label, rect.left >= 0 && rect.top >= 0)
                assertTrue(label, rect.right <= containerWidth && rect.bottom <= containerHeight)
                assertTrue(label, rect.width >= 1 && rect.height >= 1)

                val scale = min(containerWidth / imageWidth, containerHeight / imageHeight)
                assertTrue(label, abs(rect.width - imageWidth * scale) <= 1f)
                assertTrue(label, abs(rect.height - imageHeight * scale) <= 1f)
                // One axis is filled, so the image is as large as the container allows.
                assertTrue(label, rect.width >= containerWidth - 1f || rect.height >= containerHeight - 1f)
                assertTrue(label, abs(rect.left - (containerWidth - rect.width) / 2f) <= 0.5f)
                assertTrue(label, abs(rect.top - (containerHeight - rect.height) / 2f) <= 0.5f)
            }
        }
    }
}
