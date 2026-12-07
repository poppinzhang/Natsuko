package com.poppinzhang.natsuko

import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.poppinzhang.natsuko.data.ShareImportParser
import com.poppinzhang.natsuko.model.Feature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShareImportParserTest {
    @Test
    fun importsSingleImageAndRoutesToSelectedShareFeature() {
        val uri = Uri.parse("content://tests/screenshot.png")
        val intent = Intent(Intent.ACTION_SEND)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.ImageMergeShare"))
            .putExtra(Intent.EXTRA_STREAM, uri)

        assertEquals(Feature.IMAGE_MERGE, ShareImportParser.feature(intent))
        assertEquals(listOf(uri), ShareImportParser.uris(intent))
    }

    @Test
    fun importsMultiplePdfsFromExtrasAndClipDataWithoutDuplicates() {
        val first = Uri.parse("content://tests/one.pdf")
        val second = Uri.parse("content://tests/two.pdf")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.PdfToImagesShare"))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second))
        intent.clipData = ClipData.newRawUri("PDF", first)

        assertEquals(Feature.PDF_TO_IMAGES, ShareImportParser.feature(intent))
        assertEquals(listOf(first, second), ShareImportParser.uris(intent))
    }

    @Test
    fun routesSharedImagesToImageAdjustmentWithoutDuplicates() {
        val first = Uri.parse("content://tests/one.png")
        val second = Uri.parse("content://tests/two.webp")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.ImageAdjustmentShare"))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first))
        intent.clipData = ClipData.newRawUri("Images", second)

        assertEquals(Feature.IMAGE_ADJUSTMENT, ShareImportParser.feature(intent))
        assertEquals(listOf(second, first), ShareImportParser.uris(intent))
    }

    @Test
    fun routesSharedImagesToImageSplitWithoutDuplicates() {
        val first = Uri.parse("content://tests/banner.png")
        val second = Uri.parse("content://tests/poster.jpg")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.ImageSplitShare"))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first))
        intent.clipData = ClipData.newRawUri("Images", second)

        assertEquals(Feature.IMAGE_SPLIT, ShareImportParser.feature(intent))
        assertEquals(listOf(second, first), ShareImportParser.uris(intent))
    }

    @Test
    fun routesSingleSharedImageToAddWatermark() {
        val uri = Uri.parse("content://tests/photo.jpg")
        val intent = Intent(Intent.ACTION_SEND)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.AddWatermarkShare"))
            .putExtra(Intent.EXTRA_STREAM, uri)

        assertEquals(Feature.ADD_WATERMARK, ShareImportParser.feature(intent))
        assertEquals(listOf(uri), ShareImportParser.uris(intent))
    }

    @Test
    fun routesMultipleSharedImagesToAddWatermarkWithoutDuplicates() {
        val first = Uri.parse("content://tests/first.png")
        val second = Uri.parse("content://tests/second.heic")
        val third = Uri.parse("content://tests/third.webp")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.AddWatermarkShare"))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first, third))
        intent.clipData = ClipData.newRawUri("Images", second)

        assertEquals(Feature.ADD_WATERMARK, ShareImportParser.feature(intent))
        assertEquals(listOf(second, first, third), ShareImportParser.uris(intent))
    }

    @Test
    fun routesLocationSourceShareIncludingRawFiles() {
        val first = Uri.parse("content://tests/source.cr3")
        val second = Uri.parse("content://tests/source.nef")
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.CopyLocationShare"))
            .setType("application/octet-stream")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(first, second, first))

        assertEquals(Feature.COPY_LOCATION, ShareImportParser.feature(intent))
        assertEquals(listOf(first, second), ShareImportParser.uris(intent))
    }

    @Test
    fun invalidSharePayloadProducesNoInputs() {
        val intent = Intent(Intent.ACTION_SEND)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.ImagesToPdfShare"))

        assertTrue(ShareImportParser.uris(intent).isEmpty())
    }

    @Test
    fun routesTwitterImageTextShare() {
        val text = "Look https://x.com/user/status/123456789/photo/1"
        val intent = Intent(Intent.ACTION_SEND)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.DownloadTwitterImagesShare"))
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)

        assertEquals(Feature.DOWNLOAD_TWITTER_IMAGES, ShareImportParser.feature(intent))
        assertEquals(text, ShareImportParser.twitterText(intent))
    }

    @Test
    fun onlySharesThatWereNotHandledBeforeAreNew() {
        val share = Intent(Intent.ACTION_SEND)
            .setComponent(ComponentName("com.poppinzhang.natsuko", "com.poppinzhang.natsuko.share.CropBlackBorderShare"))
            .putExtra(Intent.EXTRA_STREAM, Uri.parse("content://tests/screenshot.png"))

        assertTrue(ShareImportParser.isNewShare(share))
        assertTrue(ShareImportParser.isNewShare(Intent(share).setAction(Intent.ACTION_SEND_MULTIPLE)))
        // Reopening the finished task from Recents repeats the intent with this flag.
        assertFalse(ShareImportParser.isNewShare(Intent(share).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertFalse(ShareImportParser.isNewShare(Intent(Intent.ACTION_MAIN)))
    }
}
