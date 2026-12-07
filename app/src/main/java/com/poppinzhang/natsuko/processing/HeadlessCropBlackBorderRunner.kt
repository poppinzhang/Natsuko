package com.poppinzhang.natsuko.processing

import android.content.Context
import android.net.Uri
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.data.DocumentResolver
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.data.UserStorageRepository
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.model.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Full result of a headless share-import black-border cropping batch. */
data class HeadlessCropShareResult(
    val requestedUris: List<Uri>,
    val outcome: ProcessingOutcome,
    val storageSettings: OutputStorageSettings,
    val storageFailures: List<ProcessingFailure> = emptyList(),
    val summary: HeadlessCropShareSummary,
    val status: CropBlackBorderShareStatus,
)

/**
 * Coordinates headless share-import black-border cropping without UI state.
 * Reuses the shared DocumentResolver, CropBlackBorderProcessor, OutputRepository,
 * OutputStoragePreferences, and UserStorageRepository layers directly.
 */
class HeadlessCropBlackBorderRunner(
    context: Context,
    private val documentResolver: DocumentResolver = DocumentResolver(context.applicationContext),
    private val outputRepository: OutputRepository = OutputRepository(context.applicationContext),
    private val cropProcessor: CropBlackBorderProcessor = CropBlackBorderProcessor(
        context.applicationContext,
        outputRepository,
    ),
    private val storagePreferences: OutputStoragePreferences = OutputStoragePreferences(context.applicationContext),
    private val userStorageRepository: UserStorageRepository = UserStorageRepository(context.applicationContext),
) {
    suspend fun run(uris: List<Uri>): HeadlessCropShareResult {
        val uniqueUris = uris.distinct()
        val settings = storagePreferences.read()
        if (uniqueUris.isEmpty()) return emptyResult(settings)

        val items = try {
            withContext(Dispatchers.IO) { documentResolver.resolveAll(uniqueUris) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutOfMemoryError) {
            return unexpectedFailureResult(uniqueUris, settings, text(R.string.backend_processing_failed))
        } catch (error: Exception) {
            return unexpectedFailureResult(
                uniqueUris,
                settings,
                error.userMessage(R.string.backend_processing_failed),
            )
        }
        val (valid, invalid) = items.partition(::isAcceptedCropImage)
        val importFailures = invalid.map { item ->
            ProcessingFailure(item.displayName, text(R.string.backend_image_format_unsupported))
        }

        if (valid.isEmpty()) {
            val outcome = ProcessingOutcome(outputs = emptyList(), failures = importFailures)
            val summary = HeadlessCropShareSummary(
                totalRequested = items.size,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = importFailures.size,
                userStorageEnabled = settings.enabled,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
                userStorageDirectoryLabel = null,
                allUnsupportedFormat = true,
            )
            return HeadlessCropShareResult(
                requestedUris = uniqueUris,
                outcome = outcome,
                storageSettings = settings,
                storageFailures = emptyList(),
                summary = summary,
                status = CropBlackBorderShareStatusFormatter.format(summary),
            )
        }

        val processedOutcome = try {
            val workContext = currentCoroutineContext()
            runInterruptible(Dispatchers.IO) {
                cropProcessor.process(
                    inputs = valid,
                    onPreview = null,
                    onProgress = { _, _, _ -> workContext.ensureActive() },
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: OutOfMemoryError) {
            ProcessingOutcome(
                outputs = emptyList(),
                failures = listOf(
                    ProcessingFailure(
                        text(Feature.CROP_BLACK_BORDER.titleRes),
                        text(R.string.backend_processing_failed),
                    ),
                ),
            )
        } catch (error: Exception) {
            ProcessingOutcome(
                outputs = emptyList(),
                failures = listOf(
                    ProcessingFailure(
                        text(Feature.CROP_BLACK_BORDER.titleRes),
                        error.userMessage(R.string.backend_processing_failed),
                    ),
                ),
            )
        }

        val combinedFailures = importFailures + processedOutcome.failures
        val (finalOutputs, storageFailures) = if (settings.enabled && processedOutcome.outputs.isNotEmpty()) {
            try {
                val exportResult = userStorageRepository.export(processedOutcome.outputs, settings) { _, _, _ -> }
                exportResult.outputs to exportResult.failures
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OutOfMemoryError) {
                processedOutcome.outputs to listOf(
                    ProcessingFailure(
                        text(R.string.backend_user_storage_directory),
                        text(R.string.backend_save_retry),
                    ),
                )
            } catch (error: Exception) {
                processedOutcome.outputs to listOf(
                    ProcessingFailure(
                        text(R.string.backend_user_storage_directory),
                        error.userMessage(R.string.backend_save_retry),
                    ),
                )
            }
        } else {
            processedOutcome.outputs to emptyList()
        }

        val unchangedDetail = text(R.string.backend_border_unchanged)
        val unchangedCount = finalOutputs.count { it.detail == unchangedDetail }
        val croppedCount = finalOutputs.size - unchangedCount
        val savedCount = finalOutputs.count { it.userStorage != null }
        val directoryLabel = if (settings.enabled) {
            finalOutputs.firstNotNullOfOrNull { it.userStorage?.directoryLabel }
                ?: "${settings.directoryLabel}/${Feature.CROP_BLACK_BORDER.folderName}"
        } else {
            null
        }

        val summary = HeadlessCropShareSummary(
            totalRequested = items.size,
            croppedCount = croppedCount,
            unchangedCount = unchangedCount,
            processingFailureCount = combinedFailures.size,
            userStorageEnabled = settings.enabled,
            userStorageSavedCount = savedCount,
            userStorageFailureCount = storageFailures.size,
            userStorageDirectoryLabel = directoryLabel,
            allUnsupportedFormat = false,
        )
        return HeadlessCropShareResult(
            requestedUris = uniqueUris,
            outcome = ProcessingOutcome(outputs = finalOutputs, failures = combinedFailures),
            storageSettings = settings,
            storageFailures = storageFailures,
            summary = summary,
            status = CropBlackBorderShareStatusFormatter.format(summary),
        )
    }

    private fun unexpectedFailureResult(
        uniqueUris: List<Uri>,
        settings: OutputStorageSettings,
        reason: com.poppinzhang.natsuko.model.UiText,
    ): HeadlessCropShareResult {
        val summary = HeadlessCropShareSummary(
            totalRequested = uniqueUris.size,
            croppedCount = 0,
            unchangedCount = 0,
            processingFailureCount = uniqueUris.size,
            userStorageEnabled = settings.enabled,
            userStorageSavedCount = 0,
            userStorageFailureCount = 0,
            userStorageDirectoryLabel = null,
            allUnsupportedFormat = false,
        )
        return HeadlessCropShareResult(
            requestedUris = uniqueUris,
            outcome = ProcessingOutcome(
                outputs = emptyList(),
                failures = listOf(ProcessingFailure(text(Feature.CROP_BLACK_BORDER.titleRes), reason)),
            ),
            storageSettings = settings,
            storageFailures = emptyList(),
            summary = summary,
            status = CropBlackBorderShareStatusFormatter.format(summary),
        )
    }

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")

        internal fun isAcceptedCropImage(item: InputItem): Boolean =
            isAcceptedCropImage(item.mimeType, item.displayName)

        internal fun isAcceptedCropImage(mimeType: String?, displayName: String): Boolean {
            val mime = mimeType.orEmpty().lowercase()
            val extension = displayName.substringAfterLast('.', "").lowercase()
            return mime.startsWith("image/") || extension in IMAGE_EXTENSIONS
        }

        fun emptyResult(settings: OutputStorageSettings = OutputStorageSettings()): HeadlessCropShareResult {
            val summary = HeadlessCropShareSummary(
                totalRequested = 0,
                croppedCount = 0,
                unchangedCount = 0,
                processingFailureCount = 0,
                userStorageEnabled = settings.enabled,
                userStorageSavedCount = 0,
                userStorageFailureCount = 0,
                userStorageDirectoryLabel = null,
                allUnsupportedFormat = false,
            )
            return HeadlessCropShareResult(
                requestedUris = emptyList(),
                outcome = ProcessingOutcome(outputs = emptyList()),
                storageSettings = settings,
                storageFailures = emptyList(),
                summary = summary,
                status = CropBlackBorderShareStatusFormatter.format(summary),
            )
        }
    }
}
