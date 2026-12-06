package com.poppinzhang.natsuko.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CropResultGalleryLayoutTest {

    @Test
    fun galleryColumnsMakeGoodUseOfWidthAndScaleWithSqrt() {
        assertEquals(1, cropGalleryColumns(1))
        assertEquals(2, cropGalleryColumns(2))
        assertEquals(3, cropGalleryColumns(3))
        assertEquals(2, cropGalleryColumns(4))
        assertEquals(3, cropGalleryColumns(6))
        assertEquals(3, cropGalleryColumns(9))
        assertEquals(4, cropGalleryColumns(10))
        assertEquals(4, cropGalleryColumns(16))
        assertEquals(5, cropGalleryColumns(25))
        assertEquals(10, cropGalleryColumns(100))
    }

    @Test
    fun decodeTargetSizeBoundsLargeImagesAndPreservesSmallOnes() {
        assertEquals(12 to 8, cropDecodeTargetSize(12, 8, maxWidthPx = 512, maxHeightPx = 512))
        assertEquals(512 to 256, cropDecodeTargetSize(4000, 2000, maxWidthPx = 512, maxHeightPx = 512))
        assertEquals(256 to 512, cropDecodeTargetSize(2000, 4000, maxWidthPx = 512, maxHeightPx = 512))
        assertEquals(128 to 1, cropDecodeTargetSize(8192, 1, maxWidthPx = 128, maxHeightPx = 128))
        assertEquals(1 to 128, cropDecodeTargetSize(1, 8192, maxWidthPx = 128, maxHeightPx = 128))
    }
}
