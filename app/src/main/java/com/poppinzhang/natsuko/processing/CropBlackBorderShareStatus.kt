package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.quantityText
import com.poppinzhang.natsuko.model.text

/** Pure summary of a headless share-import black-border cropping batch. */
data class HeadlessCropShareSummary(
    val totalRequested: Int,
    val croppedCount: Int,
    val unchangedCount: Int,
    val processingFailureCount: Int,
    val userStorageEnabled: Boolean,
    val userStorageSavedCount: Int,
    val userStorageFailureCount: Int,
    val userStorageDirectoryLabel: String? = null,
    val allUnsupportedFormat: Boolean = false,
) {
    val successCount: Int
        get() = croppedCount + unchangedCount
}

/** Localized completion status text and display length for headless share-import cropping. */
data class CropBlackBorderShareStatus(
    val message: UiText,
    val longDuration: Boolean,
)

/**
 * Formats concise on-screen completion prompts (sized for Android 12+ two-line system Toasts)
 * for every outcome of headless share-import black-border cropping.
 */
object CropBlackBorderShareStatusFormatter {
    fun format(summary: HeadlessCropShareSummary): CropBlackBorderShareStatus {
        if (summary.totalRequested <= 0) {
            return CropBlackBorderShareStatus(
                message = text(R.string.backend_share_no_readable_files),
                longDuration = true,
            )
        }
        if (summary.successCount <= 0) {
            val failureMessage = when {
                summary.allUnsupportedFormat ->
                    text(R.string.backend_feature_no_valid_files, text(Feature.CROP_BLACK_BORDER.titleRes))
                summary.totalRequested == 1 -> text(R.string.crop_share_single_failed)
                else -> text(R.string.crop_share_all_failed, summary.totalRequested)
            }
            return CropBlackBorderShareStatus(
                message = failureMessage,
                longDuration = true,
            )
        }

        val outcomeLine = when {
            summary.processingFailureCount > 0 -> text(
                R.string.crop_share_partial,
                summary.successCount,
                summary.totalRequested,
                summary.processingFailureCount,
            )
            summary.totalRequested == 1 && summary.unchangedCount == 1 ->
                text(R.string.crop_share_unchanged)
            summary.totalRequested == 1 ->
                text(R.string.backend_border_removed)
            else ->
                quantityText(R.plurals.crop_share_processed, summary.successCount, summary.successCount)
        }

        val storageLine = when {
            !summary.userStorageEnabled -> text(R.string.main_saved_app_directory)
            summary.userStorageFailureCount <= 0 -> {
                val label = summary.userStorageDirectoryLabel?.takeIf { it.isNotBlank() }
                    ?: "${OutputStorageSettings.DEFAULT_DIRECTORY}/${Feature.CROP_BLACK_BORDER.folderName}"
                text(R.string.crop_share_saved_to, label)
            }
            summary.userStorageSavedCount <= 0 -> text(R.string.crop_share_save_failed)
            else -> text(R.string.crop_share_save_partly_failed, summary.userStorageFailureCount)
        }

        val hasProblems = summary.processingFailureCount > 0 || summary.userStorageFailureCount > 0
        return CropBlackBorderShareStatus(
            message = text(R.string.crop_share_status_pair, outcomeLine, storageLine),
            longDuration = hasProblems,
        )
    }
}
