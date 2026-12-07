package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.quantityText
import com.poppinzhang.natsuko.model.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CropBlackBorderShareStatusTest {
    @Test
    fun missingStreamsReportsNoReadableFilesWithLongDuration() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 0,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = 0,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(text(R.string.backend_share_no_readable_files), status.message)
        assertTrue(status.longDuration)
    }

    @Test
    fun allUnsupportedFormatsReportsNoValidFilesForCropFeature() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 2,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = 2,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
                allUnsupportedFormat = true,
            ),
        )

        assertEquals(
            text(R.string.backend_feature_no_valid_files, text(Feature.CROP_BLACK_BORDER.titleRes)),
            status.message,
        )
        assertTrue(status.longDuration)
    }

    @Test
    fun singleProcessingFailureReportsSingleFailureMessage() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 1,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = 1,
                userStorageEnabled = true,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(text(R.string.crop_share_single_failed), status.message)
        assertTrue(status.longDuration)
    }

    @Test
    fun multipleProcessingFailuresReportAllFailedCount() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 3,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = 3,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(text(R.string.crop_share_all_failed, 3), status.message)
        assertTrue(status.longDuration)
    }

    @Test
    fun singleCroppedImageToAppDirectoryDistinguishesCroppedOutcome() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 1,
                croppedCount = 1,
                unchangedCount = 0,
                processingFailureCount = 0,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.backend_border_removed),
                text(R.string.main_saved_app_directory),
            ),
            status.message,
        )
        assertFalse(status.longDuration)
    }

    @Test
    fun singleUnchangedImageToAppDirectoryDistinguishesUnchangedOutcome() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 1,
                croppedCount = 0,
                unchangedCount = 1,
                processingFailureCount = 0,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.crop_share_unchanged),
                text(R.string.main_saved_app_directory),
            ),
            status.message,
        )
        assertFalse(status.longDuration)
    }

    @Test
    fun singleUnchangedImageToUserStorageIncludesDirectoryLabel() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 1,
                croppedCount = 0,
                unchangedCount = 1,
                processingFailureCount = 0,
                userStorageEnabled = true,
                userStorageSavedCount = 1,
                userStorageFailureCount = 0,
                userStorageDirectoryLabel = "Download/Natsuko/CropBlackBorder",
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.crop_share_unchanged),
                text(R.string.crop_share_saved_to, "Download/Natsuko/CropBlackBorder"),
            ),
            status.message,
        )
        assertFalse(status.longDuration)
    }

    @Test
    fun batchSuccessToUserStorageReportsProcessedCountAndDirectory() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 4,
                croppedCount = 3,
                unchangedCount = 1,
                processingFailureCount = 0,
                userStorageEnabled = true,
                userStorageSavedCount = 4,
                userStorageFailureCount = 0,
                userStorageDirectoryLabel = "MyExports/CropBlackBorder",
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                quantityText(R.plurals.crop_share_processed, 4, 4),
                text(R.string.crop_share_saved_to, "MyExports/CropBlackBorder"),
            ),
            status.message,
        )
        assertFalse(status.longDuration)
    }

    @Test
    fun userStorageCompleteFailurePreservesAppFolderHintWithLongDuration() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 1,
                croppedCount = 1,
                unchangedCount = 0,
                processingFailureCount = 0,
                userStorageEnabled = true,
                userStorageSavedCount = 0,
                userStorageFailureCount = 1,
                userStorageDirectoryLabel = "Missing/CropBlackBorder",
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.backend_border_removed),
                text(R.string.crop_share_save_failed),
            ),
            status.message,
        )
        assertTrue(status.longDuration)
    }

    @Test
    fun userStoragePartialFailureReportsUnsavedCountWithLongDuration() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 3,
                croppedCount = 3,
                unchangedCount = 0,
                processingFailureCount = 0,
                userStorageEnabled = true,
                userStorageSavedCount = 2,
                userStorageFailureCount = 1,
                userStorageDirectoryLabel = "Download/Natsuko/CropBlackBorder",
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                quantityText(R.plurals.crop_share_processed, 3, 3),
                text(R.string.crop_share_save_partly_failed, 1),
            ),
            status.message,
        )
        assertTrue(status.longDuration)
    }

    @Test
    fun partialProcessingSuccessReportsCountsAndSaveOutcomeWithLongDuration() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 3,
                croppedCount = 2,
                unchangedCount = 0,
                processingFailureCount = 1,
                userStorageEnabled = false,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.crop_share_partial, 2, 3, 1),
                text(R.string.main_saved_app_directory),
            ),
            status.message,
        )
        assertTrue(status.longDuration)
    }

    @Test
    fun partialProcessingSuccessWithUserStorageFailureReportsBothProblems() {
        val status = CropBlackBorderShareStatusFormatter.format(
            HeadlessCropShareSummary(
                totalRequested = 3,
                croppedCount = 1,
                unchangedCount = 1,
                processingFailureCount = 1,
                userStorageEnabled = true,
                userStorageSavedCount = 0,
                userStorageFailureCount = 2,
                userStorageDirectoryLabel = "Missing/CropBlackBorder",
            ),
        )

        assertEquals(
            text(
                R.string.crop_share_status_pair,
                text(R.string.crop_share_partial, 2, 3, 1),
                text(R.string.crop_share_save_failed),
            ),
            status.message,
        )
        assertTrue(status.longDuration)
    }

    @Test
    fun acceptedImagePredicateMatchesImageMimeTypesAndExtensionsOnly() {
        assertTrue(HeadlessCropBlackBorderRunner.isAcceptedCropImage("image/png", "147"))
        assertTrue(HeadlessCropBlackBorderRunner.isAcceptedCropImage("IMAGE/WEBP", "photo"))
        assertTrue(HeadlessCropBlackBorderRunner.isAcceptedCropImage(null, "Screenshot.JPG"))
        assertTrue(HeadlessCropBlackBorderRunner.isAcceptedCropImage("application/octet-stream", "frame.heic"))
        assertFalse(HeadlessCropBlackBorderRunner.isAcceptedCropImage("text/plain", "note.txt"))
        assertFalse(HeadlessCropBlackBorderRunner.isAcceptedCropImage("application/pdf", "doc.pdf"))
        assertFalse(HeadlessCropBlackBorderRunner.isAcceptedCropImage(null, "no_extension"))
    }
}
