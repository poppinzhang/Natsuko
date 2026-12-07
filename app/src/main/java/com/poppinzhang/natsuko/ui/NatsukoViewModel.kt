package com.poppinzhang.natsuko.ui

import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.model.userMessage
import com.poppinzhang.natsuko.model.checkText
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.poppinzhang.natsuko.data.AppearancePreferences
import com.poppinzhang.natsuko.data.DocumentResolver
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.data.ShareImportParser
import com.poppinzhang.natsuko.data.UserStorageRepository
import com.poppinzhang.natsuko.data.update.AppUpdater
import com.poppinzhang.natsuko.data.update.GitHubAppUpdater
import com.poppinzhang.natsuko.data.twitter.TwitterStatusLink
import com.poppinzhang.natsuko.data.twitter.SyndicationTwitterVideoSource
import com.poppinzhang.natsuko.data.twitter.TwitterAccessException
import com.poppinzhang.natsuko.data.twitter.TwitterAccessFailure
import com.poppinzhang.natsuko.data.twitter.TwitterSession
import com.poppinzhang.natsuko.data.twitter.TwitterSessionStore
import com.poppinzhang.natsuko.data.twitter.EncryptedTwitterSessionStore
import com.poppinzhang.natsuko.data.twitter.TwitterDownloadScope
import com.poppinzhang.natsuko.data.twitter.TwitterVideoSelection
import com.poppinzhang.natsuko.model.AdjustmentEdits
import com.poppinzhang.natsuko.model.AdjustmentExportSettings
import com.poppinzhang.natsuko.model.AdjustmentHistory
import com.poppinzhang.natsuko.model.AdjustmentSource
import com.poppinzhang.natsuko.model.AdjustmentTool
import com.poppinzhang.natsuko.model.CropAspect
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.GifOptions
import com.poppinzhang.natsuko.model.ImageOutputFormat
import com.poppinzhang.natsuko.model.ImagesToPdfOptions
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.MergeDirection
import com.poppinzhang.natsuko.model.MergeOptions
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.PdfOrientation
import com.poppinzhang.natsuko.model.PdfOutputMode
import com.poppinzhang.natsuko.model.PdfPagePreset
import com.poppinzhang.natsuko.model.PdfToImagesOptions
import com.poppinzhang.natsuko.model.PixelRect
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingProgress
import com.poppinzhang.natsuko.model.SplitDirection
import com.poppinzhang.natsuko.model.SplitMode
import com.poppinzhang.natsuko.model.SplitOptions
import com.poppinzhang.natsuko.model.ThemeMode
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import com.poppinzhang.natsuko.model.VisibleWatermarkOptions
import com.poppinzhang.natsuko.model.VisibleWatermarkSpacing
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkPlacement
import com.poppinzhang.natsuko.model.WatermarkType
import com.poppinzhang.natsuko.model.LocalizedIOException
import com.poppinzhang.natsuko.processing.BitmapLoader
import com.poppinzhang.natsuko.processing.ImageMergeProcessor
import com.poppinzhang.natsuko.processing.ImagePreview
import com.poppinzhang.natsuko.processing.ImageSize
import com.poppinzhang.natsuko.processing.WatermarkPreview
import com.poppinzhang.natsuko.processing.WatermarkProcessor
import com.poppinzhang.natsuko.processing.ImageSplitGeometry
import com.poppinzhang.natsuko.processing.ImageSplitProcessor
import com.poppinzhang.natsuko.processing.CropBlackBorderProcessor
import com.poppinzhang.natsuko.processing.CropBorderPreview
import com.poppinzhang.natsuko.processing.ImagesToPdfProcessor
import com.poppinzhang.natsuko.processing.SensitiveRecognition
import com.poppinzhang.natsuko.processing.recognizeSensitiveRegions
import com.poppinzhang.natsuko.processing.SensitiveInfoDetector
import com.poppinzhang.natsuko.processing.SensitiveRedactionProcessor
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer
import com.poppinzhang.natsuko.processing.PdfToImagesProcessor
import com.poppinzhang.natsuko.processing.VideoToGifProcessor
import com.poppinzhang.natsuko.processing.DownloadTwitterImagesProcessor
import com.poppinzhang.natsuko.processing.DownloadTwitterVideoProcessor
import com.poppinzhang.natsuko.processing.AdjustmentEditing
import com.poppinzhang.natsuko.processing.AdjustmentExportRequest
import com.poppinzhang.natsuko.processing.AdjustmentGeometry
import com.poppinzhang.natsuko.processing.AdjustmentTooLargeException
import com.poppinzhang.natsuko.processing.ImageAdjustmentProcessor
import com.poppinzhang.natsuko.processing.ImageAdjustmentSession
import com.poppinzhang.natsuko.processing.location.CopyLocationProcessor
import com.poppinzhang.natsuko.processing.location.LocationConflictDecision
import com.poppinzhang.natsuko.processing.location.LocationSource
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AppScreen { HOME, SETTINGS, ABOUT, CONFIGURE, CROP_ANIMATION, TWITTER_DOWNLOAD, RESULT, ADJUST_CHOOSE, ADJUST_EDIT, ADJUST_EXPORT, COPY_LOCATION_SOURCE, COPY_LOCATION_TARGETS, SPLIT_CHOOSE, SPLIT_EDIT, SPLIT_FULLSCREEN, SPLIT_PREVIEW, SPLIT_ANIMATION, MERGE_ANIMATION, REDACTION_CHOOSE, REDACTION_REVIEW, WATERMARK_CONFIGURE }

enum class TwitterLoginStep { CONSENT, SIGN_IN }

data class NatsukoUiState(
    val screen: AppScreen = AppScreen.HOME,
    val feature: Feature? = null,
    val inputs: List<InputItem> = emptyList(),
    val mergeOptions: MergeOptions = MergeOptions(),
    /** Display-sized decodes shared by the merge preview, animation, and result. Null marks an undecodable image. */
    val mergePreviews: Map<Uri, ImagePreview?> = emptyMap(),
    val mergeAnimation: MergeAnimationState? = null,
    val imagesToPdfOptions: ImagesToPdfOptions = ImagesToPdfOptions(),
    val pdfToImagesOptions: PdfToImagesOptions = PdfToImagesOptions(),
    val gifOptions: GifOptions = GifOptions(),
    val twitterLink: String = "",
    val twitterVideoSelection: TwitterVideoSelection? = null,
    val twitterLoginStep: TwitterLoginStep? = null,
    val twitterSessionActive: Boolean = false,
    val canDeleteChainedOriginals: Boolean = false,
    val deleteChainedOriginals: Boolean = false,
    val deletedOriginalsCount: Int = 0,
    val originalDeletionFailures: List<ProcessingFailure> = emptyList(),
    val isProcessing: Boolean = false,
    val progress: ProcessingProgress = ProcessingProgress(0, 1, text(R.string.backend_preparing)),
    val cropBorderPreview: CropBorderPreview? = null,
    val cropAnimationFinished: Boolean = false,
    val outcome: ProcessingOutcome? = null,
    val errorMessage: UiText? = null,
    val successMessage: UiText? = null,
    val importFailures: List<ProcessingFailure> = emptyList(),
    val storageSettings: OutputStorageSettings = OutputStorageSettings(),
    val isSavingToUserStorage: Boolean = false,
    val storageFailures: List<ProcessingFailure> = emptyList(),
    val directoryPickerRequested: Boolean = false,
    val aboutProjectId: String? = null,
    val adjustment: ImageAdjustmentState? = null,
    val copyLocation: CopyLocationUiState? = null,
    /** Several shared images: image adjustment edits only the one the user chooses. */
    val adjustmentChoices: List<InputItem> = emptyList(),
    val redaction: RedactionState? = null,
    val split: ImageSplitState? = null,
    val splitAnimation: SplitAnimationState? = null,
    /** Several shared images: image split slices only the one the user chooses. */
    val splitChoices: List<InputItem> = emptyList(),
    val watermarkOptions: WatermarkOptions = WatermarkOptions(),
    /** The batch image shown in the watermark preview and read by the invisible watermark inspection. */
    val watermarkPreviewIndex: Int = 0,
    /** Display-sized decode of the previewed image. Compose may still draw a replaced bitmap, so it is never recycled. */
    val watermarkPreviewBitmap: Bitmap? = null,
    /** Oriented dimensions of the previewed image, which the export draws on. */
    val watermarkPreviewSourceSize: ImageSize? = null,
    val watermarkPreviewLoading: Boolean = false,
    val watermarkInspection: WatermarkInspectionState = WatermarkInspectionState.Idle,
)

class NatsukoViewModel @JvmOverloads constructor(
    application: Application,
    appUpdater: AppUpdater = GitHubAppUpdater(application),
    private val twitterSessions: TwitterSessionStore = EncryptedTwitterSessionStore(application),
    private val detectSensitiveRegions: suspend (Bitmap) -> SensitiveRecognition = {
        recognizeSensitiveRegions(it, SensitiveInfoDetector(application)::detect)
    },
    private val downloadTwitterImages: (suspend (
        String,
        (Int, Int, UiText) -> Unit,
    ) -> ProcessingOutcome)? = null,
    private val downloadTwitter: (suspend (
        String,
        suspend (TwitterVideoSelection) -> TwitterDownloadScope,
        (Int, Int, UiText) -> Unit,
    ) -> ProcessingOutcome)? = null,
) : AndroidViewModel(application) {
    private val resolver = DocumentResolver(application)
    private val outputRepository = OutputRepository(application)
    private val storagePreferences = OutputStoragePreferences(application)
    private val appearancePreferences = AppearancePreferences(application)
    private val mutableThemeMode = MutableStateFlow(appearancePreferences.read())
    val themeMode: StateFlow<ThemeMode> = mutableThemeMode.asStateFlow()
    private val stopObservingAppearance = appearancePreferences.observe { mutableThemeMode.value = it }
    private val userStorageRepository = UserStorageRepository(application)
    private val mergeProcessor = ImageMergeProcessor(application, outputRepository)
    private val cropBlackBorderProcessor = CropBlackBorderProcessor(application, outputRepository)
    private val imagesToPdfProcessor = ImagesToPdfProcessor(application, outputRepository)
    private val pdfToImagesProcessor = PdfToImagesProcessor(application, outputRepository)
    private val videoToGifProcessor = VideoToGifProcessor(application, outputRepository)
    private val imageAdjustmentProcessor = ImageAdjustmentProcessor(application, outputRepository)
    private val imageSplitProcessor = ImageSplitProcessor(application, outputRepository)
    private val redactionProcessor = SensitiveRedactionProcessor(application, outputRepository)
    private val watermarkProcessor = WatermarkProcessor(application, outputRepository)
    private var watermarkPreviewJob: Job? = null
    private var watermarkPreviewGeneration = 0
    private var watermarkInspectJob: Job? = null
    private var watermarkInspectGeneration = 0
    private var redactionLoadJob: Job? = null
    private val redactionLoadMutex = Mutex()
    private val copyLocationProcessor = CopyLocationProcessor(application, outputRepository)
    private val locationSources = mutableSetOf<File>()
    private var locationDecision: CompletableDeferred<LocationConflictDecision>? = null
    private var locationImportGeneration = 0
    // Account credentials never enter UI/saved state, preferences, backups, or diagnostics.
    @Volatile private var twitterSession: TwitterSession? = null
    private val twitterSource = SyndicationTwitterVideoSource(session = { twitterSession })
    private val twitterProcessor = DownloadTwitterVideoProcessor(application, outputRepository, twitterSource)
    private val twitterImagesProcessor = DownloadTwitterImagesProcessor(application, outputRepository, twitterSource)
    private var twitterLoginDecision: CompletableDeferred<TwitterSession>? = null
    private val mutableState = MutableStateFlow(freshState())
    val state: StateFlow<NatsukoUiState> = mutableState.asStateFlow()
    private val stopObservingStorage = storagePreferences.observe { settings ->
        mutableState.update { it.copy(storageSettings = settings) }
    }

    /** App updates keep their own state: file workflows replace [state] wholesale when they reset. */
    val appUpdate = AppUpdateController(
        scope = viewModelScope,
        updater = appUpdater,
        isProcessing = { mutableState.value.let { it.isProcessing || it.isSavingToUserStorage } },
        onError = { message -> mutableState.update { it.copy(errorMessage = message) } },
    )
    private var processingJob: Job? = null
    private var importJob: Job? = null
    private var storageJob: Job? = null
    private var settingsReturnScreen = AppScreen.HOME
    private var enableAfterDirectorySelection = false
    private var twitterDownloadResult: NatsukoUiState? = null
    private var chainedOriginalOutputs: Map<Uri, OutputArtifact> = emptyMap()
    private var twitterScopeDecision: CompletableDeferred<TwitterDownloadScope>? = null
    private var adjustmentSession: ImageAdjustmentSession? = null
    private var adjustmentLoadJob: Job? = null
    private var estimateJob: Job? = null
    private var splitLoadJob: Job? = null
    // Run ids key the animation's saved playheads, so they must not repeat after process death.
    private var splitExportGeneration = System.nanoTime()
    // A stopped activity draws no frames and can never report a split or merge snap as finished.
    private val uiStarted = MutableStateFlow(true)
    private var splitLoadGeneration = 0
    private val mergePreviewLoader = BitmapLoader(application)
    private var mergePreviewJob: Job? = null
    private var mergeRunGeneration = System.nanoTime()
    private sealed interface PendingImport {
        data class Files(val feature: Feature, val uris: List<Uri>, val fromShare: Boolean) : PendingImport
        data class TwitterLink(val feature: Feature, val text: String) : PendingImport
        data object CopyLocation : PendingImport
    }

    /** An import that arrived while unexported adjustments were open; it waits for confirmation. */
    private var pendingImport: PendingImport? = null

    // Restoring does not block unrelated media work. Account actions and downloads await it.
    private val twitterSessionRestore = viewModelScope.launch {
        try {
            restoreTwitterSession()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            mutableState.update { it.copy(errorMessage = text(R.string.twitter_auth_session_load_failed)) }
        }
    }

    private suspend fun restoreTwitterSession() {
        val restored = withContext(Dispatchers.IO) { twitterSessions.read() }
        twitterSession = restored
        mutableState.update { it.copy(twitterSessionActive = restored != null) }
    }

    private suspend fun awaitTwitterSession() {
        twitterSessionRestore.join()
        // Launcher and share activities can coexist. Refresh before each action so another
        // instance's completed save or disconnect takes effect before these credentials are used.
        // A transient disk/Keystore failure aborts the action without clearing the saved session.
        try {
            restoreTwitterSession()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw LocalizedIOException(text(R.string.twitter_auth_session_load_failed))
        }
    }

    private fun freshState() = NatsukoUiState(
        storageSettings = storagePreferences.read(), twitterSessionActive = twitterSession != null,
    )

    fun setThemeMode(mode: ThemeMode) {
        mutableThemeMode.value = appearancePreferences.setThemeMode(mode)
    }

    // Installing an update closes the app, so a download or installation blocks new work like processing does.
    private fun isBusy() = mutableState.value.let { it.isProcessing || it.isSavingToUserStorage } ||
        appUpdate.state.value.blocksOtherWork

    fun acceptSelection(feature: Feature, uris: List<Uri>) = importFiles(feature, uris, fromShare = false)

    private fun importFiles(feature: Feature, uris: List<Uri>, fromShare: Boolean) {
        if (feature == Feature.COPY_LOCATION) {
            importLocationSources(uris)
            return
        }
        if (feature == Feature.DOWNLOAD_TWITTER_VIDEO || feature == Feature.DOWNLOAD_TWITTER_IMAGES) {
            mutableState.update { it.copy(errorMessage = text(R.string.backend_provide_post_link)) }
            return
        }
        if (uris.isEmpty()) return
        if (isBusy()) {
            mutableState.update { it.copy(errorMessage = text(R.string.backend_wait_before_import)) }
            return
        }
        if (deferImportForAdjustment(PendingImport.Files(feature, uris, fromShare))) return
        if (mutableState.value.feature == Feature.SENSITIVE_REDACTION) {
            // Invalidate the old review (and its export action) while new URIs are resolving.
            redactionLoadJob?.cancel()
            mutableState.value = freshState()
        }
        importJob?.cancel()
        clearTwitterChaining()
        importJob = viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { resolver.resolveAll(uris) }
            if (isBusy()) return@launch
            val (valid, invalid) = items.partition { accepts(feature, it) }
            if (valid.isEmpty()) {
                mutableState.update { it.copy(errorMessage = text(R.string.backend_feature_no_valid_files, text(feature.titleRes))) }
                return@launch
            }
            releaseLocationSources()
            // Choosing again from the watermark page keeps the typed text and settings.
            val previousWatermarkOptions = mutableState.value
                .takeIf { it.feature == Feature.ADD_WATERMARK }?.watermarkOptions ?: WatermarkOptions()
            discardWatermark()
            if (feature == Feature.ADD_WATERMARK) {
                discardAdjustment()
                discardSplit()
                mutableState.value = freshState().copy(
                    screen = AppScreen.WATERMARK_CONFIGURE,
                    feature = feature,
                    inputs = valid,
                    watermarkOptions = previousWatermarkOptions,
                    // Set with the screen, so no observer sees the page as loaded before its preview.
                    watermarkPreviewLoading = true,
                    errorMessage = invalid.takeIf { it.isNotEmpty() }?.let { text(R.string.backend_files_skipped, it.size) },
                )
                loadWatermarkPreview(0)
                return@launch
            }
            if (feature == Feature.SENSITIVE_REDACTION) {
                discardAdjustment()
                discardSplit()
                val skipped = invalid.takeIf { it.isNotEmpty() }?.let { text(R.string.backend_files_skipped, it.size) }
                if (valid.size == 1) {
                    startRedaction(valid.single(), skipped)
                } else {
                    mutableState.value = freshState().copy(
                        screen = AppScreen.REDACTION_CHOOSE, feature = feature, inputs = valid, errorMessage = skipped,
                    )
                }
                return@launch
            }
            if (feature == Feature.IMAGE_ADJUSTMENT) {
                val skipped = invalid.takeIf { it.isNotEmpty() }?.let { text(R.string.backend_files_skipped, it.size) }
                discardSplit()
                if (valid.size == 1) {
                    startAdjustment(valid.single(), skipped)
                } else {
                    // Never silently pick the first image: one image is edited, with no batch queue.
                    discardAdjustment()
                    mutableState.value = freshState().copy(
                        screen = AppScreen.ADJUST_CHOOSE,
                        feature = feature,
                        adjustmentChoices = valid,
                        errorMessage = skipped,
                    )
                }
                return@launch
            }
            if (feature == Feature.IMAGE_SPLIT) {
                val skipped = invalid.takeIf { it.isNotEmpty() }?.let { text(R.string.backend_files_skipped, it.size) }
                discardAdjustment()
                if (valid.size == 1) {
                    startSplit(valid.single(), skipped)
                } else {
                    // Never silently pick the first image: one image is split at a time.
                    discardSplit()
                    mutableState.value = freshState().copy(
                        screen = AppScreen.SPLIT_CHOOSE,
                        feature = feature,
                        splitChoices = valid,
                        errorMessage = skipped,
                    )
                }
                return@launch
            }
            discardAdjustment()
            discardSplit()
            val automatic = feature == Feature.CROP_BLACK_BORDER
            mutableState.value = NatsukoUiState(
                screen = when {
                    !automatic -> AppScreen.CONFIGURE
                    fromShare -> AppScreen.HOME
                    else -> AppScreen.CROP_ANIMATION
                },
                feature = feature,
                inputs = if (feature == Feature.VIDEO_TO_GIF) valid.take(1) else valid,
                storageSettings = storagePreferences.read(),
                errorMessage = invalid.takeIf { it.isNotEmpty() && !automatic }?.let { text(R.string.backend_files_skipped, it.size) },
                importFailures = if (automatic) invalid.map { ProcessingFailure(it.displayName, text(R.string.backend_image_format_unsupported)) } else emptyList(),
            )
            if (feature == Feature.IMAGE_MERGE) loadMergePreviews()
            if (automatic) {
                // This import is complete; process() must not cancel its own caller.
                importJob = null
                process()
            }
        }
    }

    fun openCopyLocation() {
        if (isBusy()) return
        if (deferImportForAdjustment(PendingImport.CopyLocation)) return
        importJob?.cancel()
        releaseLocationSources()
        clearTwitterChaining()
        discardAdjustment()
        discardSplit()
        discardWatermark()
        redactionLoadJob?.cancel()
        mutableState.value = freshState().copy(
            screen = AppScreen.COPY_LOCATION_SOURCE,
            feature = Feature.COPY_LOCATION,
            copyLocation = CopyLocationUiState(),
        )
    }

    fun importLocationSources(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (isBusy()) {
            mutableState.update { it.copy(errorMessage = text(R.string.backend_wait_before_import)) }
            return
        }
        if (deferImportForAdjustment(PendingImport.Files(Feature.COPY_LOCATION, uris, fromShare = false))) return
        openCopyLocation()
        val generation = locationImportGeneration
        mutableState.update { it.copy(copyLocation = CopyLocationUiState(isLoading = true)) }
        importJob = viewModelScope.launch {
            val staged = mutableListOf<LocationSource>()
            var published = false
            try {
                val candidates = withContext(Dispatchers.IO) {
                    resolver.resolveAll(uris).map { input ->
                        try {
                            val source = copyLocationProcessor.importSource(input)
                            staged += source // Own it before the cancellable dispatch back to Main.
                            LocationCandidate(input, source)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            LocationCandidate(input, error = error.userMessage(R.string.location_read_failed))
                        }
                    }
                }
                if (generation != locationImportGeneration) return@launch
                locationSources += staged.map { it.file }
                mutableState.update { it.copy(copyLocation = CopyLocationUiState(candidates = candidates)) }
                published = true
                if (candidates.size == 1) candidates.single().source?.let(::chooseLocationSource)
            } finally {
                if (!published) staged.forEach { it.file.delete() }
                if (generation == locationImportGeneration) {
                    mutableState.update { it.copy(copyLocation = it.copyLocation?.copy(isLoading = false)) }
                }
            }
        }
    }

    fun chooseLocationSource(source: LocationSource) {
        val snapshot = mutableState.value
        val location = snapshot.copyLocation ?: return
        if (isBusy() || snapshot.screen != AppScreen.COPY_LOCATION_SOURCE || location.isLoading ||
            !source.location.hasCoordinates || location.candidates.none { it.source == source }) return
        locationSources.filter { it != source.file }.forEach { it.delete() }
        locationSources.retainAll(setOf(source.file))
        mutableState.update {
            it.copy(screen = AppScreen.COPY_LOCATION_TARGETS,
                copyLocation = CopyLocationUiState(source = source, targetsPickerRequested = true))
        }
    }

    fun onLocationTargetsPickerLaunched() = mutableState.update {
        it.copy(copyLocation = it.copyLocation?.copy(targetsPickerRequested = false))
    }

    fun onLocationPickerFailure() = mutableState.update {
        it.copy(errorMessage = text(R.string.location_picker_failed),
            copyLocation = it.copyLocation?.copy(targetsPickerRequested = false))
    }

    fun acceptLocationTargets(uris: List<Uri>) {
        val snapshot = mutableState.value
        val source = snapshot.copyLocation?.source ?: return
        if (uris.isEmpty() || isBusy() || snapshot.screen != AppScreen.COPY_LOCATION_TARGETS) return
        // Mark busy before launching: duplicate picker results cannot start overlapping batches.
        mutableState.update { it.copy(isProcessing = true, errorMessage = null,
            progress = ProcessingProgress(0, 0, text(R.string.location_loading))) }
        processingJob = viewModelScope.launch {
            var unpublished: ProcessingOutcome? = null
            try {
                val result = withContext(Dispatchers.IO) {
                    val targets = resolver.resolveAll(uris)
                    copyLocationProcessor.process(source, targets,
                        onConflict = { conflict ->
                            withContext(Dispatchers.Main.immediate) {
                                val decision = CompletableDeferred<LocationConflictDecision>()
                                locationDecision = decision
                                mutableState.update { it.copy(copyLocation = it.copyLocation?.copy(conflict = conflict)) }
                                try { decision.await() } finally {
                                    locationDecision = null
                                    mutableState.update { it.copy(copyLocation = it.copyLocation?.copy(conflict = null)) }
                                }
                            }
                        },
                        onProgress = { completed, total, message ->
                            mutableState.update { it.copy(progress = ProcessingProgress(completed, total, message)) }
                        },
                    ).also { unpublished = it }
                }
                val success = result.failures.isEmpty() && result.skipped.isEmpty() && result.outputs.isNotEmpty()
                mutableState.update { it.copy(
                    screen = if (success) AppScreen.HOME else AppScreen.RESULT,
                    isProcessing = false, outcome = result, copyLocation = null,
                    successMessage = if (success) text(R.string.location_success, result.outputs.size) else null,
                ) }
                unpublished = null
                releaseLocationSources()
                if (mutableState.value.storageSettings.enabled) saveCurrentOutputs()
            } catch (_: CancellationException) {
                mutableState.update { it.copy(isProcessing = false, copyLocation = it.copyLocation?.copy(conflict = null)) }
            } catch (error: Exception) {
                mutableState.update { it.copy(isProcessing = false, errorMessage = error.userMessage(R.string.location_copy_failed)) }
            } finally {
                unpublished?.outputs?.forEach { it.file.delete() }
                unpublished?.outputs?.mapNotNull { it.file.parentFile }?.distinct()?.forEach { it.delete() }
            }
        }
    }

    fun chooseLocationConflict(decision: LocationConflictDecision) {
        locationDecision?.complete(decision)
    }

    private fun releaseLocationSources() {
        locationImportGeneration++
        locationSources.forEach { it.delete() }
        locationSources.clear()
    }

    fun handleShareIntent(intent: Intent) {
        val feature = ShareImportParser.feature(intent)
        if (feature == Feature.DOWNLOAD_TWITTER_VIDEO || feature == Feature.DOWNLOAD_TWITTER_IMAGES) {
            if (isBusy()) {
                mutableState.update { it.copy(errorMessage = text(R.string.backend_wait_before_link_import)) }
                return
            }
            val text = ShareImportParser.twitterText(intent)
            if (text == null) {
                mutableState.update { it.copy(errorMessage = text(R.string.backend_share_no_post_link)) }
                return
            }
            try {
                TwitterStatusLink.parse(text)
                openTwitterDownload(feature, text)
            } catch (error: IllegalArgumentException) {
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_share_valid_post_link)) }
            }
            return
        }
        val uris = ShareImportParser.uris(intent)
        when {
            feature == null -> mutableState.update { it.copy(errorMessage = text(R.string.backend_share_feature_unknown)) }
            uris.isEmpty() -> mutableState.update { it.copy(errorMessage = text(R.string.backend_share_no_readable_files)) }
            else -> importFiles(feature, uris, fromShare = true)
        }
    }

    fun openTwitterDownload(feature: Feature = Feature.DOWNLOAD_TWITTER_VIDEO) {
        require(feature == Feature.DOWNLOAD_TWITTER_VIDEO || feature == Feature.DOWNLOAD_TWITTER_IMAGES)
        val current = mutableState.value
        val link = if (current.feature == feature) current.twitterLink else ""
        openTwitterDownload(feature, link)
    }

    private fun openTwitterDownload(feature: Feature, link: String) {
        if (isBusy()) return
        if (deferImportForAdjustment(PendingImport.TwitterLink(feature, link))) return
        releaseLocationSources()
        importJob?.cancel()
        clearTwitterChaining()
        discardAdjustment()
        discardSplit()
        discardWatermark()
        redactionLoadJob?.cancel()
        mutableState.value = freshState().copy(
            screen = AppScreen.TWITTER_DOWNLOAD,
            feature = feature,
            twitterLink = link,
        )
    }

    fun updateTwitterLink(value: String) {
        if (isBusy()) return
        mutableState.update { it.copy(twitterLink = value.take(8192)) }
    }

    fun downloadTwitterVideo() {
        if (mutableState.value.feature != Feature.DOWNLOAD_TWITTER_VIDEO) return
        process()
    }

    fun downloadTwitterImages() {
        if (mutableState.value.feature != Feature.DOWNLOAD_TWITTER_IMAGES) return
        process()
    }

    fun downloadTwitterMedia() {
        val feature = mutableState.value.feature
        if (feature != Feature.DOWNLOAD_TWITTER_VIDEO && feature != Feature.DOWNLOAD_TWITTER_IMAGES) return
        process()
    }

    fun chooseTwitterDownloadScope(scope: TwitterDownloadScope) {
        twitterScopeDecision?.complete(scope)
    }

    fun acceptTwitterLogin() {
        if (twitterLoginDecision?.isActive == true && mutableState.value.twitterLoginStep == TwitterLoginStep.CONSENT) {
            mutableState.update { it.copy(twitterLoginStep = TwitterLoginStep.SIGN_IN) }
        }
    }

    fun completeTwitterLogin(session: TwitterSession) {
        if (mutableState.value.twitterLoginStep == TwitterLoginStep.SIGN_IN) {
            twitterLoginDecision?.complete(session)
        }
    }

    fun forgetTwitterSession() {
        if (isBusy()) return
        processingJob = viewModelScope.launch {
            mutableState.update { it.copy(isProcessing = true, errorMessage = null) }
            try {
                twitterSessionRestore.join()
                clearTwitterSession()
            } catch (_: CancellationException) {
                // Once clearing begins, its durable deletion completes even if the workflow closes.
            } catch (error: Exception) {
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.twitter_auth_session_clear_failed)) }
            } finally {
                mutableState.update { it.copy(isProcessing = false) }
            }
        }
    }

    /** A deliberate account action; it does not start a download or claim that login will help. */
    fun signInToTwitter() {
        if (isBusy() || mutableState.value.screen != AppScreen.TWITTER_DOWNLOAD) return
        processingJob = viewModelScope.launch {
            mutableState.update { it.copy(isProcessing = true, errorMessage = null) }
            try {
                awaitTwitterSession()
                if (twitterSession != null) return@launch
                val session = requestTwitterLogin(requireConsent = false)
                currentCoroutineContext().ensureActive()
                saveTwitterSession(session)
            } catch (_: CancellationException) {
                // Closing the login page leaves the input ready to edit or retry.
            } catch (error: Exception) {
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.twitter_auth_session_save_failed)) }
            } finally {
                mutableState.update { it.copy(isProcessing = false) }
            }
        }
    }

    private suspend fun clearTwitterSession() = withContext(NonCancellable + Dispatchers.IO) {
        try {
            twitterSessions.clear()
        } catch (_: Exception) {
            throw LocalizedIOException(text(R.string.twitter_auth_session_clear_failed))
        }
        twitterSession = null
        mutableState.update { it.copy(twitterSessionActive = false) }
    }

    private suspend fun saveTwitterSession(session: TwitterSession) = withContext(NonCancellable + Dispatchers.IO) {
        try {
            twitterSessions.write(session)
        } catch (_: Exception) {
            throw LocalizedIOException(text(R.string.twitter_auth_session_save_failed))
        }
        twitterSession = session
        mutableState.update { it.copy(twitterSessionActive = true) }
    }

    private suspend fun requestTwitterLogin(requireConsent: Boolean = true): TwitterSession = withContext(Dispatchers.Main.immediate) {
        val decision = CompletableDeferred<TwitterSession>()
        twitterLoginDecision = decision
        mutableState.update { it.copy(twitterLoginStep = if (requireConsent) TwitterLoginStep.CONSENT else TwitterLoginStep.SIGN_IN) }
        try {
            decision.await()
        } finally {
            decision.cancel()
            if (twitterLoginDecision === decision) {
                twitterLoginDecision = null
                mutableState.update { it.copy(twitterLoginStep = null) }
            }
        }
    }

    private suspend fun downloadTwitterWithLogin(
        action: suspend () -> ProcessingOutcome,
    ): ProcessingOutcome {
        awaitTwitterSession()
        var loginAttempted = false
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                return action()
            } catch (error: TwitterAccessException) {
                if (error.reason == TwitterAccessFailure.SESSION_EXPIRED && twitterSession != null) {
                    clearTwitterSession()
                    // Diagnose anonymously again before offering login: the post may have disappeared.
                    if (!loginAttempted) continue
                }
                if (error.reason != TwitterAccessFailure.LOGIN_REQUIRED || loginAttempted || twitterSession != null) {
                    throw error
                }
                loginAttempted = true
                val session = requestTwitterLogin()
                currentCoroutineContext().ensureActive()
                saveTwitterSession(session)
            }
        }
    }

    private suspend fun requestTwitterDownloadScope(selection: TwitterVideoSelection): TwitterDownloadScope =
        withContext(Dispatchers.Main.immediate) {
            val decision = CompletableDeferred<TwitterDownloadScope>()
            twitterScopeDecision = decision
            mutableState.update { it.copy(twitterVideoSelection = selection) }
            try {
                decision.await()
            } finally {
                if (twitterScopeDecision === decision) {
                    twitterScopeDecision = null
                    mutableState.update { it.copy(twitterVideoSelection = null) }
                }
            }
        }

    fun convertDownloadedVideoToGif(output: OutputArtifact) {
        val snapshot = mutableState.value
        if (isBusy() || snapshot.feature != Feature.DOWNLOAD_TWITTER_VIDEO ||
            output !in snapshot.outcome?.outputs.orEmpty() || !output.mimeType.startsWith("video/")) return
        try {
            checkText(output.file.isFile) { text(R.string.backend_downloaded_video_missing) }
            // Chain from the retained private copy even if the public directory grant later expires.
            val inputUri = outputRepository.shareUri(output.copy(userStorage = null))
            val input = InputItem(inputUri, output.file.name, output.mimeType)
            importJob?.cancel()
            twitterDownloadResult = snapshot
            chainedOriginalOutputs = mapOf(inputUri to output)
            mutableState.value = freshState().copy(
                screen = AppScreen.CONFIGURE,
                feature = Feature.VIDEO_TO_GIF,
                inputs = listOf(input),
                twitterLink = snapshot.twitterLink,
                canDeleteChainedOriginals = true,
            )
        } catch (error: Exception) {
            mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_downloaded_video_unreadable)) }
        }
    }

    fun mergeDownloadedImages() {
        val snapshot = mutableState.value
        val outputs = snapshot.outcome?.outputs.orEmpty()
        if (isBusy() || snapshot.feature != Feature.DOWNLOAD_TWITTER_IMAGES || outputs.isEmpty()) return
        try {
            val pairs = outputs.map { output ->
                checkText(output.mimeType.startsWith("image/")) { text(R.string.backend_downloaded_image_unreadable) }
                checkText(output.file.isFile) { text(R.string.backend_downloaded_image_missing) }
                // Chain from the retained private copy even if the public directory grant later expires.
                val inputUri = outputRepository.shareUri(output.copy(userStorage = null))
                InputItem(inputUri, output.file.name, output.mimeType) to output
            }
            importJob?.cancel()
            twitterDownloadResult = snapshot
            chainedOriginalOutputs = pairs.associate { (input, output) -> input.uri to output }
            mutableState.value = freshState().copy(
                screen = AppScreen.CONFIGURE,
                feature = Feature.IMAGE_MERGE,
                inputs = pairs.map { it.first },
                twitterLink = snapshot.twitterLink,
                canDeleteChainedOriginals = true,
            )
            loadMergePreviews()
        } catch (error: Exception) {
            mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_downloaded_image_unreadable)) }
        }
    }

    /** Decodes one small preview per merge input, in output order, for as long as it is still wanted. */
    private fun loadMergePreviews() {
        mergePreviewJob?.cancel()
        val uris = mutableState.value.inputs.map { it.uri }
        mergePreviewJob = viewModelScope.launch {
            for (uri in uris) {
                if (mutableState.value.let { it.feature != Feature.IMAGE_MERGE || it.inputs.none { input -> input.uri == uri } }) continue
                // Retain ownership across the dispatcher boundary so cancellation cannot leak
                // a bitmap decoded just before this job stops waiting for it.
                var decoded: ImagePreview? = null
                try {
                    val preview = withContext(Dispatchers.IO) {
                        runCatching { mergePreviewLoader.decodePreview(uri).also { decoded = it } }.getOrNull()
                    }
                    var published = false
                    mutableState.update { state ->
                        published = state.feature == Feature.IMAGE_MERGE && state.inputs.any { it.uri == uri }
                        if (published) state.copy(mergePreviews = state.mergePreviews + (uri to preview)) else state
                    }
                    if (published) decoded = null
                } finally {
                    decoded?.bitmap?.recycle()
                }
            }
        }
    }

    fun reorderInput(from: Int, to: Int) {
        mutableState.update { state ->
            if (from !in state.inputs.indices || to !in state.inputs.indices) return@update state
            val changed = state.inputs.toMutableList()
            val item = changed.removeAt(from)
            changed.add(to, item)
            state.copy(inputs = changed)
        }
    }

    fun removeInput(index: Int) {
        mutableState.update { state ->
            val remaining = state.inputs.filterIndexed { itemIndex, _ -> itemIndex != index }
            val hasChained = remaining.any { it.uri in chainedOriginalOutputs }
            state.copy(
                inputs = remaining,
                mergePreviews = state.mergePreviews.filterKeys { uri -> remaining.any { it.uri == uri } },
                canDeleteChainedOriginals = hasChained,
                deleteChainedOriginals = if (hasChained) state.deleteChainedOriginals else false,
            )
        }
    }

    fun updateDeleteChainedOriginals(delete: Boolean) {
        if (isBusy()) return
        mutableState.update { state ->
            if (!state.canDeleteChainedOriginals) state else state.copy(deleteChainedOriginals = delete)
        }
    }

    fun updateMergeDirection(value: MergeDirection) = mutableState.update {
        it.copy(mergeOptions = it.mergeOptions.copy(direction = value))
    }

    fun updateMergeColor(value: Int) = mutableState.update {
        it.copy(mergeOptions = it.mergeOptions.copy(fillColor = value))
    }

    fun updateMergeSpacing(value: Int) = mutableState.update {
        it.copy(
            mergeOptions = it.mergeOptions.copy(
                spacingPx = value.coerceIn(MergeOptions.MIN_SPACING_PX, MergeOptions.MAX_SPACING_PX),
            ),
        )
    }

    fun updatePdfOutputMode(value: PdfOutputMode) = mutableState.update {
        it.copy(imagesToPdfOptions = it.imagesToPdfOptions.copy(outputMode = value))
    }

    fun updatePdfPagePreset(value: PdfPagePreset) = mutableState.update {
        it.copy(imagesToPdfOptions = it.imagesToPdfOptions.copy(pagePreset = value))
    }

    fun updatePdfOrientation(value: PdfOrientation) = mutableState.update {
        it.copy(imagesToPdfOptions = it.imagesToPdfOptions.copy(orientation = value))
    }

    fun updatePdfMargin(value: Int) = mutableState.update {
        it.copy(imagesToPdfOptions = it.imagesToPdfOptions.copy(marginPoints = value.coerceIn(0, 72)))
    }

    fun updateImageFormat(value: ImageOutputFormat) = mutableState.update {
        it.copy(pdfToImagesOptions = it.pdfToImagesOptions.copy(format = value))
    }

    fun updateImageScale(value: Float) = mutableState.update {
        it.copy(pdfToImagesOptions = it.pdfToImagesOptions.copy(scale = value.coerceIn(1f, 3f)))
    }

    fun updateJpegQuality(value: Int) = mutableState.update {
        it.copy(pdfToImagesOptions = it.pdfToImagesOptions.copy(jpegQuality = value.coerceIn(60, 100)))
    }

    fun updateGifFps(value: Int) = mutableState.update {
        it.copy(gifOptions = it.gifOptions.copy(framesPerSecond = value.coerceIn(1, 30)))
    }

    fun updateGifInterval(value: Long) = mutableState.update {
        it.copy(gifOptions = it.gifOptions.copy(sampleIntervalMs = value.coerceIn(50, 2000)))
    }

    fun updateGifWidth(value: Int) = mutableState.update {
        it.copy(gifOptions = it.gifOptions.copy(maxWidth = value.coerceIn(240, 1080)))
    }

    fun updateGifLoop(value: Int) = mutableState.update {
        it.copy(gifOptions = it.gifOptions.copy(loopCount = value.coerceIn(0, 100)))
    }

    fun process() {
        if (isBusy()) return
        importJob?.cancel()
        val snapshot = mutableState.value
        val feature = snapshot.feature ?: return
        val animateCrop = snapshot.screen == AppScreen.CROP_ANIMATION
        if (feature == Feature.COPY_LOCATION) return // Targets start their own automatic batch.
        if (feature == Feature.SENSITIVE_REDACTION) {
            (snapshot.redaction as? RedactionState.Review)?.let(::exportRedaction)
            return
        }
        if (feature == Feature.IMAGE_ADJUSTMENT) {
            saveAdjustment()
            return
        }
        if (feature == Feature.DOWNLOAD_TWITTER_VIDEO || feature == Feature.DOWNLOAD_TWITTER_IMAGES) {
            try {
                TwitterStatusLink.parse(snapshot.twitterLink)
            } catch (error: IllegalArgumentException) {
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_enter_valid_post_link)) }
                return
            }
        } else if (feature == Feature.IMAGE_SPLIT) {
            val split = snapshot.split
            if (snapshot.screen != AppScreen.SPLIT_EDIT && snapshot.screen != AppScreen.SPLIT_PREVIEW) return
            if (split?.canSplit != true || split.plan == null) {
                mutableState.update { it.copy(errorMessage = text(R.string.split_axis_too_small)) }
                return
            }
        } else if (snapshot.inputs.isEmpty()) {
            mutableState.update { it.copy(errorMessage = text(R.string.backend_select_file)) }
            return
        }
        if (feature == Feature.ADD_WATERMARK) {
            if (snapshot.screen != AppScreen.WATERMARK_CONFIGURE) return
            watermarkOptionsError(snapshot.watermarkOptions)?.let { message ->
                mutableState.update { it.copy(errorMessage = message) }
                return
            }
            dismissWatermarkInspection()
        }
        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            var unpublishedOutcome: ProcessingOutcome? = null
            suspend fun discardUnpublishedOutcome() {
                val outputs = unpublishedOutcome?.outputs ?: return
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        outputs.forEach { it.file.delete() }
                        outputs.mapNotNull { it.file.parentFile }.distinct().forEach { it.delete() }
                    }
                }
                unpublishedOutcome = null
            }
            val splitAnimation = if (feature == Feature.IMAGE_SPLIT) SplitAnimationState(++splitExportGeneration) else null
            val mergeAnimation = if (feature == Feature.IMAGE_MERGE) MergeAnimationState(++mergeRunGeneration) else null
            mutableState.update {
                it.copy(
                    screen = when {
                        splitAnimation != null -> AppScreen.SPLIT_ANIMATION
                        mergeAnimation != null -> AppScreen.MERGE_ANIMATION
                        else -> it.screen
                    },
                    splitAnimation = splitAnimation,
                    mergeAnimation = mergeAnimation,
                    isProcessing = true,
                    progress = ProcessingProgress(0, 1, text(R.string.backend_preparing_processing)),
                    errorMessage = null,
                    storageFailures = emptyList(),
                    deletedOriginalsCount = 0,
                    originalDeletionFailures = emptyList(),
                )
            }
            try {
                var mergedInputUris: Set<Uri>? = null
                val result = withContext(Dispatchers.IO) {
                    val workContext = currentCoroutineContext()
                    val progress: (Int, Int, UiText) -> Unit = { completed, total, message ->
                        workContext.ensureActive()
                        mutableState.update {
                            it.copy(progress = ProcessingProgress(completed, total.coerceAtLeast(1), message))
                        }
                    }
                    when (feature) {
                        Feature.CROP_BLACK_BORDER -> cropBlackBorderProcessor.process(
                            snapshot.inputs,
                            onPreview = if (animateCrop) { preview ->
                                workContext.ensureActive()
                                mutableState.update { it.copy(cropBorderPreview = preview) }
                            } else null,
                            onProgress = progress,
                        ).also { unpublishedOutcome = it }
                        Feature.IMAGE_MERGE -> mergeProcessor.processWithMergedInputs(
                            snapshot.inputs, snapshot.mergeOptions, progress, checkpoint = { workContext.ensureActive() },
                        ).also {
                            mergedInputUris = it.mergedInputs.mapTo(mutableSetOf()) { input -> input.uri }
                            // The merged file waits for the snap; a cancelled snap must remove it.
                            unpublishedOutcome = it.outcome
                        }.outcome
                        Feature.IMAGES_TO_PDF -> imagesToPdfProcessor.process(snapshot.inputs, snapshot.imagesToPdfOptions, progress)
                        Feature.PDF_TO_IMAGES -> pdfToImagesProcessor.process(snapshot.inputs, snapshot.pdfToImagesOptions, progress)
                        Feature.VIDEO_TO_GIF -> videoToGifProcessor.process(snapshot.inputs.first(), snapshot.gifOptions, progress)
                        Feature.DOWNLOAD_TWITTER_VIDEO -> downloadTwitterWithLogin {
                            downloadTwitter?.invoke(snapshot.twitterLink, ::requestTwitterDownloadScope, progress)
                                ?: twitterProcessor.process(snapshot.twitterLink, ::requestTwitterDownloadScope, progress)
                        }.also {
                            // Retain ownership across withContext's cancellable dispatch back to Main.
                            unpublishedOutcome = it
                        }
                        Feature.DOWNLOAD_TWITTER_IMAGES -> downloadTwitterWithLogin {
                            downloadTwitterImages?.invoke(snapshot.twitterLink, progress)
                                ?: twitterImagesProcessor.process(snapshot.twitterLink, progress)
                        }.also {
                            // Retain ownership across withContext's cancellable dispatch back to Main.
                            unpublishedOutcome = it
                        }
                        Feature.IMAGE_SPLIT -> {
                            val split = checkNotNull(snapshot.split)
                            imageSplitProcessor.process(
                                input = split.input,
                                source = checkNotNull(split.source),
                                plan = checkNotNull(split.plan),
                                checkpoint = { workContext.ensureActive() },
                                onProgress = progress,
                            ).also { unpublishedOutcome = it }
                        }
                        Feature.ADD_WATERMARK -> watermarkProcessor.process(
                            snapshot.inputs, snapshot.watermarkOptions, progress,
                        ).also { unpublishedOutcome = it }
                        Feature.SENSITIVE_REDACTION -> error("Redaction exports through exportRedaction()")
                        Feature.IMAGE_ADJUSTMENT -> error("Image adjustment exports through saveAdjustment()")
                        Feature.COPY_LOCATION -> error("Location copying starts after target selection")
                    }
                }
                val outcome = result.copy(failures = snapshot.importFailures + result.failures)
                if (mergeAnimation != null) {
                    mutableState.update { it.copy(mergeAnimation = mergeAnimation.copy(phase = MergeAnimationPhase.MERGED)) }
                    // Chained originals are deleted only after this wait: cancelling the snap discards
                    // the merged image and must leave every original in place. Publish at once when
                    // nobody is watching, as a hidden snap would withhold the result.
                    state.combine(uiStarted) { current, started ->
                        !started || current.mergeAnimation?.phase == MergeAnimationPhase.FINISHED
                    }.first { it }
                }
                val originalsToDelete = if (snapshot.deleteChainedOriginals && outcome.outputs.isNotEmpty()) {
                    when (feature) {
                        Feature.VIDEO_TO_GIF -> listOfNotNull(chainedOriginalOutputs[snapshot.inputs.first().uri])
                        Feature.IMAGE_MERGE -> {
                            val merged = mergedInputUris.orEmpty()
                            snapshot.inputs
                                .filter { it.uri in merged }
                                .mapNotNull { chainedOriginalOutputs[it.uri] }
                        }
                        else -> emptyList()
                    }
                } else {
                    emptyList()
                }
                var deletedOriginalsCount = 0
                var originalDeletionFailures = emptyList<ProcessingFailure>()
                if (originalsToDelete.isNotEmpty()) {
                    currentCoroutineContext().ensureActive()
                    mutableState.update {
                        it.copy(progress = ProcessingProgress(0, 0, text(R.string.backend_deleting_originals)))
                    }
                    // Deleting the originals commits the run. Switching dispatchers inside the
                    // non-cancellable scope keeps a cancel that lands mid-deletion from throwing
                    // on the way back, which would discard the result after its sources are gone.
                    val deletion = withContext(NonCancellable) {
                        withContext(Dispatchers.IO) { userStorageRepository.deleteOutputs(originalsToDelete) }
                    }
                    deletedOriginalsCount = deletion.fullyDeletedCount
                    originalDeletionFailures = deletion.failures
                    pruneDeletedOriginalsFromTwitterResult(deletion.deletedPrivateFiles)
                }
                // A fast batch waits for the highlight. A slow batch can finish after the UI has
                // already reported completion. A bad first input has no preview and never waits.
                if (animateCrop && mutableState.value.cropBorderPreview != null) {
                    state.first { it.cropAnimationFinished }
                }
                if (splitAnimation != null) {
                    mutableState.update { it.copy(splitAnimation = splitAnimation.copy(phase = SplitAnimationPhase.EXPORTED)) }
                    // Publish at once when nobody is watching, so a finished export is never
                    // withheld from the result list or the user directory by a hidden snap.
                    state.combine(uiStarted) { current, started ->
                        !started || current.splitAnimation?.phase == SplitAnimationPhase.FINISHED
                    }.first { it }
                }
                val automaticSuccess = feature == Feature.CROP_BLACK_BORDER && !animateCrop && outcome.failures.isEmpty() && outcome.outputs.isNotEmpty()
                chainedOriginalOutputs = emptyMap()
                mutableState.update {
                    it.copy(
                        screen = if (automaticSuccess) AppScreen.HOME else AppScreen.RESULT,
                        isProcessing = false,
                        cropBorderPreview = null,
                        cropAnimationFinished = false,
                        splitAnimation = null,
                        mergeAnimation = null,
                        outcome = outcome,
                        deletedOriginalsCount = deletedOriginalsCount,
                        originalDeletionFailures = originalDeletionFailures,
                        successMessage = if (automaticSuccess) text(R.string.backend_crop_success, outcome.outputs.size) else null,
                    )
                }
                unpublishedOutcome = null
                if (mutableState.value.storageSettings.enabled) saveCurrentOutputs()
            } catch (error: Throwable) {
                discardUnpublishedOutcome()
                mutableState.update {
                    val next = when {
                        animateCrop -> freshState()
                        splitAnimation != null -> it.copy(screen = snapshot.screen, splitAnimation = null)
                        mergeAnimation != null -> it.copy(screen = snapshot.screen, mergeAnimation = null)
                        else -> it
                    }
                    next.copy(
                        isProcessing = false,
                        errorMessage = if (error is CancellationException) next.errorMessage
                            else error.userMessage(R.string.backend_processing_failed),
                    )
                }
            }
        }
    }

    fun cancelProcessing() {
        processingJob?.cancel()
    }

    fun setUiStarted(started: Boolean) {
        uiStarted.value = started
    }

    fun finishSplitAnimation(runId: Long) = mutableState.update { state ->
        val animation = state.splitAnimation
        if (animation?.runId == runId && animation.phase == SplitAnimationPhase.EXPORTED) {
            state.copy(splitAnimation = animation.copy(phase = SplitAnimationPhase.FINISHED))
        } else state
    }

    fun finishMergeAnimation(runId: Long) = mutableState.update { state ->
        val animation = state.mergeAnimation
        if (animation?.runId == runId && animation.phase == MergeAnimationPhase.MERGED) {
            state.copy(mergeAnimation = animation.copy(phase = MergeAnimationPhase.FINISHED))
        } else state
    }

    fun finishCropAnimation(preview: CropBorderPreview? = mutableState.value.cropBorderPreview) = mutableState.update {
        if (it.screen == AppScreen.CROP_ANIMATION && preview != null && it.cropBorderPreview === preview) it.copy(cropAnimationFinished = true)
        else it
    }

    fun dismissError() = mutableState.update { it.copy(errorMessage = null) }

    fun openResults() {
        if (mutableState.value.outcome == null || mutableState.value.isProcessing) return
        mutableState.update { it.copy(screen = AppScreen.RESULT) }
    }

    fun openSettings() {
        if (isBusy() || mutableState.value.screen == AppScreen.SETTINGS) return
        settingsReturnScreen = mutableState.value.screen
        appUpdate.clearResult()
        mutableState.update { it.copy(screen = AppScreen.SETTINGS) }
    }

    fun openAbout() {
        if (isBusy() || mutableState.value.screen != AppScreen.HOME) return
        importJob?.cancel()
        mutableState.update { it.copy(screen = AppScreen.ABOUT, aboutProjectId = null) }
    }

    fun openOpenSourceProject(id: String) {
        if (mutableState.value.screen != AppScreen.ABOUT) return
        mutableState.update { it.copy(aboutProjectId = id) }
    }

    fun setSaveToUserStorage(enabled: Boolean) {
        if (isBusy()) return
        if (enabled && !userStorageRepository.hasDirectoryPermission(mutableState.value.storageSettings)) {
            enableAfterDirectorySelection = true
            mutableState.update { it.copy(directoryPickerRequested = true) }
            return
        }
        val settings = storagePreferences.setEnabled(enabled)
        mutableState.update { it.copy(storageSettings = settings) }
        if (enabled) saveCurrentOutputs()
    }

    fun requestUserStorageDirectory() {
        if (isBusy()) return
        enableAfterDirectorySelection = false
        mutableState.update { it.copy(directoryPickerRequested = true) }
    }

    fun onDirectoryPickerLaunched() = mutableState.update { it.copy(directoryPickerRequested = false) }

    fun onDirectoryPickerFailure() {
        enableAfterDirectorySelection = false
        mutableState.update { it.copy(directoryPickerRequested = false, errorMessage = text(R.string.backend_directory_picker_failed)) }
    }

    fun onUserStorageDirectorySelected(uri: Uri?) {
        val enable = enableAfterDirectorySelection
        enableAfterDirectorySelection = false
        mutableState.update { it.copy(directoryPickerRequested = false) }
        if (uri == null || isBusy()) return
        mutableState.update { it.copy(isSavingToUserStorage = true, errorMessage = null, progress = ProcessingProgress(0, 1, text(R.string.backend_checking_directory_access))) }
        storageJob = viewModelScope.launch {
            var directoryAccepted = false
            try {
                val label = withContext(Dispatchers.IO) { userStorageRepository.retainDirectoryPermission(uri) }
                var settings = storagePreferences.setDirectory(uri, label)
                if (enable) settings = storagePreferences.setEnabled(true)
                mutableState.update { it.copy(storageSettings = settings, storageFailures = emptyList()) }
                directoryAccepted = true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_directory_write_permission_failed)) }
            } finally {
                mutableState.update { it.copy(isSavingToUserStorage = false) }
            }
            if (directoryAccepted && mutableState.value.storageSettings.enabled) saveCurrentOutputs()
        }
    }

    fun restoreDefaultUserStorageDirectory() {
        if (isBusy()) return
        val settings = storagePreferences.setDirectory(null)
        mutableState.update { it.copy(storageSettings = settings, storageFailures = emptyList()) }
        if (settings.enabled) saveCurrentOutputs()
    }

    fun retryUserStorageSave() {
        if (isBusy()) return
        if (!userStorageRepository.hasDirectoryPermission(mutableState.value.storageSettings)) {
            enableAfterDirectorySelection = true
            mutableState.update { it.copy(directoryPickerRequested = true) }
        } else {
            saveCurrentOutputs()
        }
    }

    private fun saveCurrentOutputs() {
        val snapshot = mutableState.value
        val outcome = snapshot.outcome ?: return
        if (snapshot.isSavingToUserStorage || !snapshot.storageSettings.enabled || outcome.outputs.isEmpty()) return
        mutableState.update {
            it.copy(isSavingToUserStorage = true, storageFailures = emptyList(), progress = ProcessingProgress(0, outcome.outputs.size, text(R.string.backend_saving_user_storage)))
        }
        storageJob = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    userStorageRepository.export(outcome.outputs, snapshot.storageSettings) { completed, total, message ->
                        mutableState.update { it.copy(progress = ProcessingProgress(completed, total.coerceAtLeast(1), message)) }
                    }
                }
                mutableState.update { it.copy(outcome = outcome.copy(outputs = result.outputs), storageFailures = result.failures) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutableState.update { it.copy(storageFailures = listOf(ProcessingFailure(text(R.string.backend_user_storage_directory), error.userMessage(R.string.backend_save_retry)))) }
            } finally {
                mutableState.update {
                    val showFailures = it.feature in setOf(Feature.CROP_BLACK_BORDER, Feature.COPY_LOCATION) && it.storageFailures.isNotEmpty()
                    it.copy(
                        isSavingToUserStorage = false,
                        screen = if (showFailures) AppScreen.RESULT else it.screen,
                        successMessage = if (showFailures) null else it.successMessage,
                    )
                }
            }
        }
    }

    fun back() {
        if (mutableState.value.screen in ANIMATION_SCREENS) {
            cancelProcessing()
            return
        }
        if (isBusy()) return
        importJob?.cancel()
        val screen = mutableState.value.screen
        if (screen == AppScreen.ABOUT) {
            mutableState.update {
                if (it.aboutProjectId != null) it.copy(aboutProjectId = null)
                else it.copy(screen = AppScreen.HOME)
            }
        } else if (screen == AppScreen.SETTINGS) {
            mutableState.update { it.copy(screen = settingsReturnScreen) }
        } else if (screen == AppScreen.ADJUST_EXPORT) {
            // Returning to the editor keeps every edit and export choice without a discard prompt.
            leaveAdjustmentExport()
        } else if (screen == AppScreen.ADJUST_EDIT && hasUnexportedAdjustment()) {
            pendingImport = null
            mutableState.update { it.copy(adjustment = it.adjustment?.copy(confirmDiscard = true, gesture = null)) }
        } else if (screen == AppScreen.SPLIT_FULLSCREEN) {
            exitSplitFullscreen()
        } else if (screen == AppScreen.SPLIT_PREVIEW) {
            closeSplitPreview()
        } else if (twitterDownloadResult != null && mutableState.value.feature in setOf(Feature.VIDEO_TO_GIF, Feature.IMAGE_MERGE)) {
            mutableState.value = checkNotNull(twitterDownloadResult).copy(storageSettings = storagePreferences.read())
            clearTwitterChaining()
        } else {
            clearTwitterChaining()
            discardAdjustment()
            discardSplit()
            discardWatermark()
            redactionLoadJob?.cancel()
            releaseLocationSources()
            mutableState.value = freshState()
        }
    }

    fun reset() {
        val snapshot = mutableState.value
        if (snapshot.screen in ANIMATION_SCREENS) {
            cancelProcessing()
            return
        }
        if (snapshot.isSavingToUserStorage || (snapshot.feature == Feature.COPY_LOCATION && snapshot.isProcessing)) return
        releaseLocationSources()
        importJob?.cancel()
        processingJob?.cancel()
        clearTwitterChaining()
        discardAdjustment()
        discardSplit()
        discardWatermark()
        redactionLoadJob?.cancel()
        mutableState.value = freshState()
    }

    fun chooseAdjustmentImage(item: InputItem) {
        val state = mutableState.value
        if (isBusy() || state.screen != AppScreen.ADJUST_CHOOSE || item !in state.adjustmentChoices) return
        startAdjustment(item)
    }

    fun selectAdjustmentTool(tool: AdjustmentTool) = mutableState.update { state ->
        val adjustment = state.adjustment
        if (adjustment == null || state.screen != AppScreen.ADJUST_EDIT) state
        else state.copy(adjustment = adjustment.copy(tool = tool, gesture = null))
    }

    fun rotateAdjustment(clockwise: Boolean) = editAdjustment { edits, source ->
        AdjustmentEditing.rotate(edits, source.width, source.height, clockwise)
    }

    fun flipAdjustment(horizontal: Boolean) = editAdjustment { edits, source ->
        AdjustmentEditing.flip(edits, source.width, source.height, horizontal)
    }

    fun selectAdjustmentAspect(aspect: CropAspect) = editAdjustment { edits, source ->
        AdjustmentEditing.selectAspect(edits, source.width, source.height, aspect)
    }

    fun swapAdjustmentAspect() = editAdjustment { edits, source ->
        AdjustmentEditing.swapAspect(edits, source.width, source.height)
    }

    fun nudgeAdjustmentStraighten(tenths: Int) = editAdjustment { edits, _ ->
        AdjustmentEditing.setStraighten(edits, edits.straightenTenths + tenths)
    }

    fun setAdjustmentScale(scale: Double) = editAdjustment { edits, _ -> AdjustmentEditing.setScale(edits, scale) }

    /** A typed width or height becomes one proportional reduction of the current edited size. */
    fun setAdjustmentTargetSize(width: Int? = null, height: Int? = null) = editAdjustment { edits, source ->
        val resolved = AdjustmentGeometry.resolve(source.width, source.height, edits)
        when {
            width != null -> AdjustmentEditing.setScale(edits, AdjustmentEditing.scaleForWidth(resolved, width))
            height != null -> AdjustmentEditing.setScale(edits, AdjustmentEditing.scaleForHeight(resolved, height))
            else -> edits
        }
    }

    fun resetAdjustmentTool(tool: AdjustmentTool) = editAdjustment { edits, source ->
        when (tool) {
            AdjustmentTool.CROP -> AdjustmentEditing.resetCrop(edits)
            AdjustmentTool.STRAIGHTEN -> AdjustmentEditing.resetStraighten(edits)
            AdjustmentTool.ROTATE -> AdjustmentEditing.resetRotation(edits, source.width, source.height)
            AdjustmentTool.MIRROR -> AdjustmentEditing.resetMirror(edits, source.width, source.height)
            AdjustmentTool.RESIZE -> AdjustmentEditing.resetScale(edits)
        }
    }

    /** Clears every edit, including the size reduction, as one undoable step. */
    fun restoreAdjustmentOriginal() = editAdjustment { _, _ -> AdjustmentEdits() }

    /** Continuous slider value; [commit] records the finished gesture as one undo step. */
    fun updateAdjustmentStraighten(tenths: Int, commit: Boolean) = updateAdjustmentGesture(commit) { edits, _ ->
        AdjustmentEditing.setStraighten(edits, tenths)
    }

    /** Continuous crop drag; [commit] records the finished gesture as one undo step. */
    fun updateAdjustmentCrop(crop: PixelRect, commit: Boolean) = updateAdjustmentGesture(commit) { edits, source ->
        AdjustmentEditing.setCrop(edits, source.width, source.height, crop)
    }

    fun cancelAdjustmentGesture() = mutableState.update { state ->
        state.copy(adjustment = state.adjustment?.copy(gesture = null))
    }

    /** Records the unfinished gesture, for example when a slider is released. */
    fun commitAdjustmentGesture() = mutableState.update { state ->
        val adjustment = state.adjustment
        val gesture = adjustment?.gesture
        if (gesture == null) state else state.copy(adjustment = adjustment.copy(history = adjustment.history.record(gesture), gesture = null))
    }

    fun undoAdjustment() = updateAdjustmentHistory { it.undo() }

    fun redoAdjustment() = updateAdjustmentHistory { it.redo() }

    fun openAdjustmentExport() {
        val state = mutableState.value
        val adjustment = state.adjustment ?: return
        if (isBusy() || state.screen != AppScreen.ADJUST_EDIT || adjustment.source == null || adjustment.exportSettings == null) return
        mutableState.update {
            it.copy(
                screen = AppScreen.ADJUST_EXPORT,
                adjustment = adjustment.copy(history = adjustment.history.record(adjustment.edits), gesture = null),
            )
        }
        requestAdjustmentEstimate(debounce = false)
    }

    fun updateAdjustmentExportSettings(settings: AdjustmentExportSettings) {
        if (isBusy() || mutableState.value.screen != AppScreen.ADJUST_EXPORT) return
        val checked = settings.copy(
            quality = settings.quality.takeIf { it in AdjustmentExportSettings.QUALITIES } ?: AdjustmentExportSettings.DEFAULT_QUALITY,
            background = settings.background.takeIf {
                it == AdjustmentExportSettings.BACKGROUND_WHITE || it == AdjustmentExportSettings.BACKGROUND_BLACK
            } ?: AdjustmentExportSettings.BACKGROUND_WHITE,
        )
        mutableState.update { it.copy(adjustment = it.adjustment?.copy(exportSettings = checked)) }
        requestAdjustmentEstimate(debounce = true)
    }

    fun retryAdjustmentEstimate() = requestAdjustmentEstimate(debounce = false, force = true)

    /** Leaves a size limit failure for the editor's size reduction tool; nothing is reduced automatically. */
    fun reduceAdjustmentSize() {
        if (isBusy() || mutableState.value.screen != AppScreen.ADJUST_EXPORT) return
        leaveAdjustmentExport(AdjustmentTool.RESIZE)
    }

    /** Commits the trial file that matches the current parameters, waiting for it if necessary. */
    fun saveAdjustment() {
        val state = mutableState.value
        val adjustment = state.adjustment ?: return
        val source = adjustment.source ?: return
        val request = adjustment.exportRequest ?: return
        val session = adjustmentSession ?: return
        if (isBusy() || state.screen != AppScreen.ADJUST_EXPORT) return
        val saved = adjustment.history.present
        // An encode already running for these parameters is reused through the session cache.
        val estimate = adjustment.estimate
        if (!(estimate is AdjustmentEstimate.Calculating && estimate.request == request && estimateJob?.isActive == true)) {
            estimateJob?.cancel()
        }
        processingJob?.cancel()
        processingJob = viewModelScope.launch {
            val stage: (UiText) -> Unit = { message -> mutableState.update { it.copy(progress = ProcessingProgress(0, 0, message)) } }
            mutableState.update {
                it.copy(
                    isProcessing = true,
                    progress = ProcessingProgress(0, 0, text(R.string.backend_adjust_waiting)),
                    errorMessage = null,
                    storageFailures = emptyList(),
                )
            }
            try {
                val output = withContext(Dispatchers.IO) {
                    val bytes = session.encode(adjustment.input, source, request, stage)
                    setAdjustmentEstimate(request, AdjustmentEstimate.Ready(request, bytes))
                    session.commit(adjustment.input, request, stage)
                }
                estimateJob?.cancel()
                mutableState.update {
                    it.copy(
                        screen = AppScreen.RESULT,
                        isProcessing = false,
                        outcome = ProcessingOutcome(listOf(output)),
                        successMessage = null,
                        adjustment = it.adjustment?.copy(exportedEdits = saved, estimate = AdjustmentEstimate.Idle),
                    )
                }
                if (mutableState.value.storageSettings.enabled) saveCurrentOutputs()
            } catch (_: CancellationException) {
                mutableState.update { it.copy(isProcessing = false) }
                requestAdjustmentEstimate(debounce = false)
            } catch (error: Throwable) {
                mutableState.update { it.copy(isProcessing = false, errorMessage = error.userMessage(R.string.backend_adjust_export_failed)) }
                requestAdjustmentEstimate(debounce = false)
            }
        }
    }

    /** From the result screen: continue from the saved edits and save another version. */
    fun continueAdjustmentEditing() {
        val state = mutableState.value
        if (isBusy() || state.screen != AppScreen.RESULT || state.adjustment?.source == null) return
        mutableState.update { it.copy(screen = AppScreen.ADJUST_EDIT) }
    }

    fun confirmDiscardAdjustment() {
        val pending = pendingImport
        pendingImport = null
        clearTwitterChaining()
        discardAdjustment()
        mutableState.value = freshState()
        when (pending) {
            is PendingImport.Files -> importFiles(pending.feature, pending.uris, pending.fromShare)
            is PendingImport.TwitterLink -> openTwitterDownload(pending.feature, pending.text)
            PendingImport.CopyLocation -> openCopyLocation()
            null -> Unit
        }
    }

    private fun clearTwitterChaining() {
        twitterDownloadResult = null
        chainedOriginalOutputs = emptyMap()
    }

    private fun pruneDeletedOriginalsFromTwitterResult(deletedPrivateFiles: Set<File>) {
        if (deletedPrivateFiles.isEmpty()) return
        val previous = twitterDownloadResult ?: return
        val previousOutcome = previous.outcome ?: return
        val deletedOutputs = previousOutcome.outputs.filter { it.file in deletedPrivateFiles }
        val remainingOutputs = previousOutcome.outputs.filterNot { it.file in deletedPrivateFiles }
        if (remainingOutputs.isEmpty()) {
            clearTwitterChaining()
            return
        }
        val deletedLabels = deletedOutputs.mapTo(mutableSetOf()) { it.label }
        val remainingStorageFailures = previous.storageFailures.filterNot { it.source in deletedLabels }
        twitterDownloadResult = previous.copy(
            outcome = previousOutcome.copy(outputs = remainingOutputs),
            storageFailures = remainingStorageFailures,
        )
    }

    fun dismissDiscardAdjustment() {
        pendingImport = null
        mutableState.update { it.copy(adjustment = it.adjustment?.copy(confirmDiscard = false)) }
    }

    private fun deferImportForAdjustment(request: PendingImport): Boolean {
        if (!hasUnexportedAdjustment()) return false
        pendingImport = request
        mutableState.update { it.copy(adjustment = it.adjustment?.copy(confirmDiscard = true)) }
        return true
    }

    private fun hasUnexportedAdjustment(): Boolean = mutableState.value.let {
        (it.screen == AppScreen.ADJUST_EDIT || it.screen == AppScreen.ADJUST_EXPORT) && it.adjustment?.hasUnexportedEdits == true
    }

    private fun startAdjustment(input: InputItem, message: UiText? = null) {
        discardAdjustment()
        val session = imageAdjustmentProcessor.openSession()
        adjustmentSession = session
        mutableState.value = freshState().copy(
            screen = AppScreen.ADJUST_EDIT,
            feature = Feature.IMAGE_ADJUSTMENT,
            adjustment = ImageAdjustmentState(input),
            errorMessage = message,
        )
        adjustmentLoadJob = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val work = currentCoroutineContext()
                    imageAdjustmentProcessor.load(input) { work.ensureActive() }
                }
                if (adjustmentSession !== session) return@launch
                mutableState.update { state ->
                    state.copy(
                        adjustment = state.adjustment?.copy(
                            source = loaded.source,
                            preview = loaded.preview,
                            exportSettings = loaded.source.defaultExportSettings(),
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (adjustmentSession !== session) return@launch
                mutableState.update {
                    it.copy(adjustment = it.adjustment?.copy(loadError = error.userMessage(R.string.backend_image_invalid)))
                }
            }
        }
    }

    /** Ends the image adjustment workflow and deletes its temporary files. */
    private fun discardAdjustment() {
        adjustmentLoadJob?.cancel()
        adjustmentLoadJob = null
        estimateJob?.cancel()
        estimateJob = null
        adjustmentSession?.close()
        adjustmentSession = null
    }

    private fun leaveAdjustmentExport(tool: AdjustmentTool? = null) {
        estimateJob?.cancel()
        adjustmentSession?.releaseRender()
        mutableState.update { state ->
            val adjustment = state.adjustment ?: return@update state
            state.copy(
                screen = AppScreen.ADJUST_EDIT,
                adjustment = adjustment.copy(
                    tool = tool ?: adjustment.tool,
                    // A finished trial stays valid while the edits remain unchanged.
                    estimate = adjustment.estimate.takeIf { it is AdjustmentEstimate.Ready } ?: AdjustmentEstimate.Idle,
                ),
            )
        }
    }

    private fun editAdjustment(transform: (AdjustmentEdits, AdjustmentSource) -> AdjustmentEdits) = mutableState.update { state ->
        val adjustment = state.adjustment
        val source = adjustment?.source
        if (adjustment == null || source == null || state.screen != AppScreen.ADJUST_EDIT) return@update state
        val next = transform(adjustment.history.present, source)
        state.copy(adjustment = adjustment.copy(history = adjustment.history.record(next), gesture = null))
    }

    /** Gestures start from the last recorded edits, so each value replaces the previous preview. */
    private fun updateAdjustmentGesture(commit: Boolean, transform: (AdjustmentEdits, AdjustmentSource) -> AdjustmentEdits) =
        mutableState.update { state ->
            val adjustment = state.adjustment
            val source = adjustment?.source
            if (adjustment == null || source == null || state.screen != AppScreen.ADJUST_EDIT) return@update state
            val next = transform(adjustment.history.present, source)
            state.copy(
                adjustment = if (commit) {
                    adjustment.copy(history = adjustment.history.record(next), gesture = null)
                } else {
                    adjustment.copy(gesture = next)
                },
            )
        }

    private fun updateAdjustmentHistory(transform: (AdjustmentHistory) -> AdjustmentHistory) =
        mutableState.update { state ->
            val adjustment = state.adjustment
            if (adjustment?.source == null || state.screen != AppScreen.ADJUST_EDIT) return@update state
            state.copy(adjustment = adjustment.copy(history = transform(adjustment.history), gesture = null))
        }

    /**
     * Encodes the current parameters in the background. A change marks the previous size stale at
     * once; rapid changes are merged, and late results from superseded requests are ignored.
     */
    private fun requestAdjustmentEstimate(debounce: Boolean, force: Boolean = false) {
        val state = mutableState.value
        val adjustment = state.adjustment ?: return
        val source = adjustment.source ?: return
        val request = adjustment.exportRequest ?: return
        val session = adjustmentSession ?: return
        if (state.screen != AppScreen.ADJUST_EXPORT) return
        val current = adjustment.estimate
        if (!force && current.request == request &&
            (current is AdjustmentEstimate.Ready || current is AdjustmentEstimate.Calculating && estimateJob?.isActive == true)
        ) return
        estimateJob?.cancel()
        setAdjustmentEstimate(request, AdjustmentEstimate.Calculating(request, text(R.string.adjust_calculating)))
        estimateJob = viewModelScope.launch {
            if (debounce) delay(ESTIMATE_DELAY_MS)
            try {
                val bytes = withContext(Dispatchers.IO) {
                    session.encode(adjustment.input, source, request) { stage ->
                        setAdjustmentEstimate(request, AdjustmentEstimate.Calculating(request, stage))
                    }
                }
                setAdjustmentEstimate(request, AdjustmentEstimate.Ready(request, bytes))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                setAdjustmentEstimate(
                    request,
                    AdjustmentEstimate.Failed(
                        request,
                        error.userMessage(R.string.backend_adjust_export_failed),
                        error is AdjustmentTooLargeException,
                    ),
                )
            }
        }
    }

    /** Applies an estimate only while it still describes the current edits and export settings. */
    private fun setAdjustmentEstimate(request: AdjustmentExportRequest, estimate: AdjustmentEstimate) = mutableState.update { state ->
        val adjustment = state.adjustment
        if (adjustment?.exportRequest != request) state else state.copy(adjustment = adjustment.copy(estimate = estimate))
    }

    fun chooseRedactionImage(item: InputItem) {
        val state = mutableState.value
        if (isBusy() || state.screen != AppScreen.REDACTION_CHOOSE || item !in state.inputs) return
        startRedaction(item)
    }

    private fun startRedaction(input: InputItem, message: UiText? = null) {
        redactionLoadJob?.cancel()
        mutableState.value = freshState().copy(
            screen = AppScreen.REDACTION_REVIEW, feature = Feature.SENSITIVE_REDACTION,
            redaction = RedactionState.Loading, errorMessage = message,
        )
        redactionLoadJob = viewModelScope.launch {
            var unpublished: Bitmap? = null
            try {
                // A native decode or OCR call can take time to release memory on cancellation.
                // Serialize replacements so rapid imports cannot accumulate full-size bitmaps.
                val review = redactionLoadMutex.withLock {
                    val bitmap = withContext(Dispatchers.IO) {
                        redactionProcessor.load(input.uri).also { unpublished = it }
                    }
                    mutableState.update { it.copy(redaction = RedactionState.Recognizing) }
                    val detection = withContext(Dispatchers.Default) { detectSensitiveRegions(bitmap) }
                    val notice = when {
                        detection.textFailed && detection.visualsFailed -> text(R.string.redaction_recognition_failed)
                        detection.textFailed -> text(R.string.redaction_text_failed)
                        detection.visualsFailed -> text(R.string.redaction_visuals_failed)
                        detection.regions.isEmpty() -> text(R.string.redaction_no_detections)
                        else -> null
                    }
                    RedactionState.Review(bitmap, detection.regions, notice)
                }
                ensureActive()
                mutableState.update { it.copy(redaction = review) }
                // Compose can retain this bitmap for drawing. Drop references on exit and
                // let Android reclaim it only after both the UI and workers have released it.
                unpublished = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                mutableState.update { it.copy(redaction = RedactionState.Failed(error.userMessage(R.string.backend_image_invalid))) }
            } catch (_: OutOfMemoryError) {
                ensureActive()
                mutableState.update { it.copy(redaction = RedactionState.Failed(text(R.string.redaction_memory_limit))) }
            } finally {
                unpublished?.recycle()
            }
        }
    }

    fun addRedactionRegion(review: RedactionState.Review, region: Rect) {
        if (isBusy() || mutableState.value.redaction !== review) return
        val mask = SensitiveRedactionProcessor.clamp(region, review.bitmap) ?: return
        mutableState.update { it.copy(redaction = review.copy(regions = review.regions + mask)) }
    }

    fun removeRedactionRegion(review: RedactionState.Review, index: Int) {
        if (isBusy() || mutableState.value.redaction !== review || index !in review.regions.indices) return
        mutableState.update { it.copy(redaction = review.copy(regions = review.regions.toMutableList().apply { removeAt(index) })) }
    }

    fun updateRedactionStyle(review: RedactionState.Review, style: RedactionStyleRenderer) {
        if (isBusy() || mutableState.value.redaction !== review) return
        mutableState.update { it.copy(redaction = review.copy(style = style)) }
    }

    fun exportRedaction(review: RedactionState.Review) {
        val state = mutableState.value
        if (isBusy() || state.screen != AppScreen.REDACTION_REVIEW || state.redaction !== review || review.regions.isEmpty()) return
        mutableState.update { it.copy(isProcessing = true, errorMessage = null, progress = ProcessingProgress(0, 0, text(R.string.redaction_saving))) }
        processingJob = viewModelScope.launch {
            var unpublished: OutputArtifact? = null
            try {
                val artifact = withContext(Dispatchers.IO) {
                    val work = currentCoroutineContext()
                    redactionProcessor.export(review.bitmap, review.regions, review.style) { work.ensureActive() }.also { unpublished = it }
                }
                mutableState.update {
                    it.copy(screen = AppScreen.RESULT, redaction = null, isProcessing = false, outcome = ProcessingOutcome(listOf(artifact)))
                }
                unpublished = null
                if (mutableState.value.storageSettings.enabled) saveCurrentOutputs()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ensureActive()
                mutableState.update { it.copy(errorMessage = error.userMessage(R.string.backend_write_image_failed)) }
            } catch (_: OutOfMemoryError) {
                ensureActive()
                mutableState.update { it.copy(errorMessage = text(R.string.redaction_memory_limit)) }
            } finally {
                unpublished?.file?.let { file ->
                    withContext(NonCancellable + Dispatchers.IO) {
                        file.delete()
                        file.parentFile?.delete()
                    }
                }
                mutableState.update { if (it.redaction === review) it.copy(isProcessing = false) else it }
            }
        }
    }

    fun chooseSplitImage(item: InputItem) {
        val state = mutableState.value
        if (isBusy() || state.screen != AppScreen.SPLIT_CHOOSE || item !in state.splitChoices) return
        startSplit(item)
    }

    fun updateSplitDirection(direction: SplitDirection) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy() || split.options.direction == direction) return@update state
        val source = split.source
        val maxParts = source?.let {
            ImageSplitGeometry.maxPartsFor(it.width, it.height, direction)
        } ?: SplitOptions.MAX_PARTS
        val clampedParts = split.options.parts.coerceIn(SplitOptions.MIN_PARTS, maxParts.coerceAtLeast(SplitOptions.MIN_PARTS))
        val maxDividerWidth = source?.let {
            ImageSplitGeometry.maxDividerWidthFor(it.width, it.height, direction, clampedParts)
        } ?: SplitOptions.MAX_DIVIDER_WIDTH_PX
        val clampedDividerWidth = split.options.dividerWidthPx.coerceIn(SplitOptions.MIN_DIVIDER_WIDTH_PX, maxDividerWidth)
        val equalDividers = source?.let {
            ImageSplitGeometry.equalDividerFractions(
                ImageSplitGeometry.axisLength(it.width, it.height, direction),
                clampedParts,
                clampedDividerWidth,
            )
        } ?: ImageSplitGeometry.equalDividers(clampedParts)
        state.copy(
            split = split.copy(
                options = split.options.copy(
                    direction = direction,
                    parts = clampedParts,
                    dividerWidthPx = clampedDividerWidth,
                    freeDividers = equalDividers,
                ),
                selectedDividerIndex = null,
            ),
        )
    }

    fun updateSplitParts(parts: Int) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy()) return@update state
        val source = split.source
        val maxParts = split.effectiveMaxParts.coerceAtLeast(SplitOptions.MIN_PARTS)
        val clamped = parts.coerceIn(SplitOptions.MIN_PARTS, maxParts)
        val maxDividerWidth = source?.let {
            ImageSplitGeometry.maxDividerWidthFor(it.width, it.height, split.options.direction, clamped)
        } ?: SplitOptions.MAX_DIVIDER_WIDTH_PX
        val clampedDividerWidth = split.options.dividerWidthPx.coerceIn(SplitOptions.MIN_DIVIDER_WIDTH_PX, maxDividerWidth)
        if (clamped == split.options.parts &&
            clampedDividerWidth == split.options.dividerWidthPx &&
            split.options.freeDividers.size == clamped - 1
        ) return@update state
        val equalDividers = source?.let {
            ImageSplitGeometry.equalDividerFractions(
                ImageSplitGeometry.axisLength(it.width, it.height, split.options.direction),
                clamped,
                clampedDividerWidth,
            )
        } ?: ImageSplitGeometry.equalDividers(clamped)
        state.copy(
            split = split.copy(
                options = split.options.copy(
                    parts = clamped,
                    dividerWidthPx = clampedDividerWidth,
                    freeDividers = equalDividers,
                ),
                selectedDividerIndex = null,
            ),
        )
    }

    fun updateSplitDividerWidth(widthPx: Int) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy()) return@update state
        val clamped = widthPx.coerceIn(SplitOptions.MIN_DIVIDER_WIDTH_PX, split.effectiveMaxDividerWidthPx)
        if (clamped == split.options.dividerWidthPx) return@update state
        val source = split.source
        val updatedFree = if (split.options.mode == SplitMode.EQUAL && source != null) {
            ImageSplitGeometry.equalDividerFractions(
                ImageSplitGeometry.axisLength(source.width, source.height, split.options.direction),
                split.options.parts,
                clamped,
            )
        } else {
            split.options.freeDividers
        }
        state.copy(
            split = split.copy(
                options = split.options.copy(
                    dividerWidthPx = clamped,
                    freeDividers = updatedFree,
                ),
            ),
        )
    }

    fun updateSplitMode(mode: SplitMode) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy() || split.options.mode == mode) return@update state
        val source = split.source
        val parts = split.options.parts.coerceIn(SplitOptions.MIN_PARTS, split.effectiveMaxParts.coerceAtLeast(SplitOptions.MIN_PARTS))
        val equalDividers = source?.let {
            ImageSplitGeometry.equalDividerFractions(
                ImageSplitGeometry.axisLength(it.width, it.height, split.options.direction),
                parts,
                split.options.dividerWidthPx,
            )
        } ?: ImageSplitGeometry.equalDividers(parts)
        val dividers = when (mode) {
            SplitMode.EQUAL -> equalDividers
            SplitMode.FREE -> if (split.options.freeDividers.size == parts - 1 && split.options.mode == SplitMode.FREE) {
                split.options.freeDividers
            } else {
                equalDividers
            }
        }
        state.copy(
            split = split.copy(
                options = split.options.copy(mode = mode, freeDividers = dividers),
                selectedDividerIndex = if (mode == SplitMode.EQUAL) null else split.selectedDividerIndex,
            ),
        )
    }

    fun selectSplitDivider(index: Int?) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (split.options.mode != SplitMode.FREE) return@update state
        val valid = index?.takeIf { it in 0 until (split.options.parts - 1) }
        state.copy(split = split.copy(selectedDividerIndex = valid))
    }

    fun moveSplitDivider(dividerIndex: Int, targetFraction: Double) = mutableState.update { state ->
        val split = state.split ?: return@update state
        val source = split.source ?: return@update state
        if (isBusy() || split.options.mode != SplitMode.FREE) return@update state
        val updated = ImageSplitGeometry.moveDivider(source.width, source.height, split.options, dividerIndex, targetFraction)
        state.copy(
            split = split.copy(
                options = split.options.copy(freeDividers = updated),
                selectedDividerIndex = dividerIndex.takeIf { it in updated.indices },
            ),
        )
    }

    fun nudgeSplitDivider(dividerIndex: Int, deltaPx: Int) = mutableState.update { state ->
        val split = state.split ?: return@update state
        val source = split.source ?: return@update state
        if (isBusy() || split.options.mode != SplitMode.FREE) return@update state
        val updated = ImageSplitGeometry.nudgeDivider(source.width, source.height, split.options, dividerIndex, deltaPx)
        state.copy(
            split = split.copy(
                options = split.options.copy(freeDividers = updated),
                selectedDividerIndex = dividerIndex.takeIf { it in updated.indices },
            ),
        )
    }

    fun resetSplitDividers() = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy()) return@update state
        val source = split.source
        val equalDividers = source?.let {
            ImageSplitGeometry.equalDividerFractions(
                ImageSplitGeometry.axisLength(it.width, it.height, split.options.direction),
                split.options.parts,
                split.options.dividerWidthPx,
            )
        } ?: ImageSplitGeometry.equalDividers(split.options.parts)
        state.copy(
            split = split.copy(
                options = split.options.copy(freeDividers = equalDividers),
                selectedDividerIndex = null,
            ),
        )
    }

    fun openSplitFullscreen() = mutableState.update { state ->
        val split = state.split
        if (isBusy() || state.screen != AppScreen.SPLIT_EDIT || split?.source == null || split.preview == null) state
        else state.copy(screen = AppScreen.SPLIT_FULLSCREEN)
    }

    fun exitSplitFullscreen() = mutableState.update { state ->
        if (state.screen != AppScreen.SPLIT_FULLSCREEN) state else state.copy(screen = AppScreen.SPLIT_EDIT)
    }

    fun openSplitPreview() = mutableState.update { state ->
        val split = state.split
        if (isBusy() ||
            (state.screen != AppScreen.SPLIT_EDIT && state.screen != AppScreen.SPLIT_FULLSCREEN) ||
            split?.canSplit != true || split.plan == null
        ) state
        else state.copy(screen = AppScreen.SPLIT_PREVIEW)
    }

    fun closeSplitPreview() = mutableState.update { state ->
        if (state.screen != AppScreen.SPLIT_PREVIEW) state else state.copy(screen = AppScreen.SPLIT_EDIT)
    }

    fun updateSplitPreviewSpacing(spacingPx: Int) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy()) return@update state
        val clamped = spacingPx.coerceIn(SplitOptions.MIN_PREVIEW_SPACING_PX, SplitOptions.MAX_PREVIEW_SPACING_PX)
        state.copy(split = split.copy(options = split.options.copy(previewSpacingPx = clamped)))
    }

    fun updateSplitPreviewBackground(color: Int) = mutableState.update { state ->
        val split = state.split ?: return@update state
        if (isBusy()) return@update state
        state.copy(split = split.copy(options = split.options.copy(previewBackgroundColor = color)))
    }

    fun continueSplitEditing() = mutableState.update { state ->
        if (isBusy() || state.screen != AppScreen.RESULT || state.split?.source == null) state
        else state.copy(screen = AppScreen.SPLIT_EDIT)
    }

    private fun startSplit(input: InputItem, message: UiText? = null) {
        discardSplit()
        val generation = ++splitLoadGeneration
        mutableState.value = freshState().copy(
            screen = AppScreen.SPLIT_EDIT,
            feature = Feature.IMAGE_SPLIT,
            split = ImageSplitState(input),
            errorMessage = message,
        )
        splitLoadJob = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val work = currentCoroutineContext()
                    imageSplitProcessor.load(input) { work.ensureActive() }
                }
                if (generation != splitLoadGeneration) return@launch
                mutableState.update { state ->
                    val current = state.split ?: return@update state
                    val maxParts = ImageSplitGeometry.maxPartsFor(
                        loaded.source.width,
                        loaded.source.height,
                        current.options.direction,
                    ).coerceAtLeast(SplitOptions.MIN_PARTS)
                    val clampedParts = current.options.parts.coerceIn(SplitOptions.MIN_PARTS, maxParts)
                    state.copy(
                        split = current.copy(
                            source = loaded.source,
                            preview = loaded.preview,
                            options = current.options.copy(
                                parts = clampedParts,
                                freeDividers = ImageSplitGeometry.equalDividers(clampedParts),
                            ),
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (generation != splitLoadGeneration) return@launch
                mutableState.update {
                    it.copy(split = it.split?.copy(loadError = error.userMessage(R.string.backend_image_invalid)))
                }
            }
        }
    }

    private fun discardSplit() {
        splitLoadGeneration++
        splitLoadJob?.cancel()
        splitLoadJob = null
    }

    fun selectWatermarkPreview(index: Int) {
        val state = mutableState.value
        if (isBusy() || !isWatermarkConfiguring(state) || index !in state.inputs.indices || index == state.watermarkPreviewIndex) return
        // An open result describes the previous image, so it never stays over another preview.
        dismissWatermarkInspection()
        mutableState.update { it.copy(watermarkPreviewIndex = index, watermarkPreviewLoading = true) }
        loadWatermarkPreview(index)
    }

    fun removeWatermarkInput(index: Int) {
        val state = mutableState.value
        if (isBusy() || !isWatermarkConfiguring(state) || index !in state.inputs.indices) return
        val remaining = state.inputs.filterIndexed { itemIndex, _ -> itemIndex != index }
        if (remaining.isEmpty()) {
            discardWatermark()
            mutableState.update {
                it.copy(
                    inputs = remaining,
                    watermarkPreviewIndex = 0,
                    watermarkPreviewBitmap = null,
                    watermarkPreviewSourceSize = null,
                    watermarkPreviewLoading = false,
                )
            }
            return
        }
        val current = state.watermarkPreviewIndex
        // Removing an earlier image keeps the previewed one; removing the previewed one shows its successor.
        val nextIndex = (if (index < current) current - 1 else current).coerceIn(0, remaining.lastIndex)
        val previewChanged = remaining[nextIndex].uri != state.inputs.getOrNull(current)?.uri
        if (previewChanged) dismissWatermarkInspection()
        mutableState.update {
            it.copy(
                inputs = remaining,
                watermarkPreviewIndex = nextIndex,
                watermarkPreviewLoading = it.watermarkPreviewLoading || previewChanged,
            )
        }
        if (previewChanged) loadWatermarkPreview(nextIndex)
    }

    fun updateWatermarkType(type: WatermarkType) = updateWatermarkOptions { it.copy(type = type) }

    /** Text beyond either limit is kept so the field can show its error; only extreme pastes are cut. */
    fun updateWatermarkText(text: String) = updateWatermarkOptions { options ->
        var limited = text.take(MAX_WATERMARK_FIELD_LENGTH)
        if (limited.length < text.length && limited.lastOrNull()?.isHighSurrogate() == true) limited = limited.dropLast(1)
        options.copy(text = limited)
    }

    /**
     * Tiled and single marks have different natural angles. A rotation still at the old layout's
     * default follows the new one; an angle the user chose is kept.
     */
    fun updateWatermarkPlacement(placement: WatermarkPlacement) = updateWatermarkVisible { visible ->
        if (visible.placement == placement) return@updateWatermarkVisible visible
        val wasTiled = visible.placement == WatermarkPlacement.TILED
        val tiled = placement == WatermarkPlacement.TILED
        val rotation = when {
            wasTiled && !tiled && visible.rotationDegrees == WatermarkOptions.DEFAULT_TILED_ROTATION ->
                WatermarkOptions.DEFAULT_SINGLE_ROTATION
            !wasTiled && tiled && visible.rotationDegrees == WatermarkOptions.DEFAULT_SINGLE_ROTATION ->
                WatermarkOptions.DEFAULT_TILED_ROTATION
            else -> visible.rotationDegrees
        }
        visible.copy(placement = placement, rotationDegrees = rotation)
    }

    fun updateWatermarkColor(color: Int) = updateWatermarkVisible { it.copy(color = color) }

    fun updateWatermarkOpacity(opacity: Int) = updateWatermarkVisible {
        it.copy(opacityPercent = opacity.coerceIn(WatermarkOptions.MIN_OPACITY, WatermarkOptions.MAX_OPACITY))
    }

    fun updateWatermarkSize(size: Int) = updateWatermarkVisible {
        it.copy(sizePercent = size.coerceIn(WatermarkOptions.MIN_SIZE_PERCENT, WatermarkOptions.MAX_SIZE_PERCENT))
    }

    fun updateWatermarkRotation(degrees: Int) = updateWatermarkVisible {
        it.copy(rotationDegrees = degrees.coerceIn(WatermarkOptions.MIN_ROTATION, WatermarkOptions.MAX_ROTATION))
    }

    fun updateWatermarkSpacing(spacing: VisibleWatermarkSpacing) = updateWatermarkVisible { it.copy(spacing = spacing) }

    fun updateWatermarkStrength(strength: InvisibleWatermarkStrength) = updateWatermarkOptions {
        it.copy(invisible = it.invisible.copy(strength = strength))
    }

    /** Reads an invisible watermark from the previewed image, offline and without writing anything. */
    fun inspectCurrentWatermark() {
        val state = mutableState.value
        if (isBusy() || !isWatermarkConfiguring(state)) return
        val item = state.inputs.getOrNull(state.watermarkPreviewIndex) ?: return
        watermarkInspectJob?.cancel()
        val generation = ++watermarkInspectGeneration
        mutableState.update { it.copy(watermarkInspection = WatermarkInspectionState.Scanning(item.displayName)) }
        watermarkInspectJob = viewModelScope.launch {
            val result = try {
                val extracted = withContext(Dispatchers.IO) {
                    val work = currentCoroutineContext()
                    watermarkProcessor.extractInvisibleWatermark(item.uri) { work.ensureActive() }
                }
                val text = extracted.text
                if (extracted.found && text != null) {
                    WatermarkInspectionState.Found(item.displayName, text)
                } else {
                    WatermarkInspectionState.NotFound(item.displayName)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                WatermarkInspectionState.Failed(item.displayName, error.userMessage(R.string.backend_watermark_inspect_failed))
            }
            mutableState.update {
                if (generation == watermarkInspectGeneration && it.watermarkInspection is WatermarkInspectionState.Scanning) {
                    it.copy(watermarkInspection = result)
                } else {
                    it
                }
            }
        }
    }

    fun dismissWatermarkInspection() {
        watermarkInspectGeneration++
        watermarkInspectJob?.cancel()
        watermarkInspectJob = null
        mutableState.update {
            if (it.watermarkInspection == WatermarkInspectionState.Idle) it
            else it.copy(watermarkInspection = WatermarkInspectionState.Idle)
        }
    }

    private fun isWatermarkConfiguring(state: NatsukoUiState) =
        state.feature == Feature.ADD_WATERMARK && state.screen == AppScreen.WATERMARK_CONFIGURE

    private fun updateWatermarkOptions(transform: (WatermarkOptions) -> WatermarkOptions) = mutableState.update { state ->
        if (!isWatermarkConfiguring(state)) state else state.copy(watermarkOptions = transform(state.watermarkOptions))
    }

    private fun updateWatermarkVisible(transform: (VisibleWatermarkOptions) -> VisibleWatermarkOptions) =
        updateWatermarkOptions { it.copy(visible = transform(it.visible)) }

    private fun watermarkOptionsError(options: WatermarkOptions): UiText? = when {
        options.trimmedText.isEmpty() -> text(R.string.backend_watermark_empty_text)
        options.type == WatermarkType.VISIBLE && options.trimmedText.length > WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH ->
            text(R.string.backend_watermark_visible_text_too_long, WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH)
        options.type == WatermarkType.INVISIBLE && options.invisibleByteCount() !in 1..WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES ->
            text(R.string.backend_watermark_invisible_text_too_long, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
        else -> null
    }

    /**
     * Decodes a display-sized preview of input [index]. The previous preview stays (dimmed) until the
     * new one is ready, and a superseded decode is recycled because nothing ever drew it.
     */
    private fun loadWatermarkPreview(index: Int) {
        watermarkPreviewJob?.cancel()
        val generation = ++watermarkPreviewGeneration
        val item = mutableState.value.inputs.getOrNull(index)
        if (item == null) {
            mutableState.update {
                it.copy(watermarkPreviewBitmap = null, watermarkPreviewSourceSize = null, watermarkPreviewLoading = false)
            }
            return
        }
        mutableState.update { it.copy(watermarkPreviewLoading = true) }
        watermarkPreviewJob = viewModelScope.launch {
            // Retain ownership across the dispatcher boundary so cancellation cannot leak
            // a bitmap decoded just before this job stops waiting for it.
            var decoded: WatermarkPreview? = null
            try {
                val preview = withContext(Dispatchers.IO) {
                    try {
                        watermarkProcessor.decodePreview(item.uri).also { decoded = it }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                }
                var published = false
                mutableState.update { state ->
                    published = generation == watermarkPreviewGeneration && state.feature == Feature.ADD_WATERMARK &&
                        state.inputs.getOrNull(state.watermarkPreviewIndex)?.uri == item.uri
                    if (!published) {
                        state
                    } else {
                        // An undecodable image shows the unavailable notice; the export reports its reason.
                        state.copy(
                            watermarkPreviewBitmap = preview?.bitmap,
                            watermarkPreviewSourceSize = preview?.sourceSize,
                            watermarkPreviewLoading = false,
                        )
                    }
                }
                if (published) decoded = null
            } finally {
                decoded?.bitmap?.recycle()
            }
        }
    }

    /** Stops the preview decode and any inspection. Published bitmaps are left for Compose and the GC. */
    private fun discardWatermark() {
        watermarkPreviewGeneration++
        watermarkPreviewJob?.cancel()
        watermarkPreviewJob = null
        watermarkInspectGeneration++
        watermarkInspectJob?.cancel()
        watermarkInspectJob = null
    }

    override fun onCleared() {
        twitterSession = null
        twitterLoginDecision?.cancel()
        stopObservingAppearance()
        stopObservingStorage()
        releaseLocationSources()
        discardAdjustment()
        discardSplit()
        discardWatermark()
        redactionLoadJob?.cancel()
        if (mutableState.value.feature == Feature.SENSITIVE_REDACTION) {
            mutableState.update { it.copy(redaction = null, inputs = emptyList()) }
        }
        super.onCleared()
    }

    private fun accepts(feature: Feature, item: InputItem): Boolean {
        val mime = item.mimeType.orEmpty().lowercase()
        val extension = item.displayName.substringAfterLast('.', "").lowercase()
        return when (feature) {
            Feature.CROP_BLACK_BORDER, Feature.IMAGE_MERGE, Feature.IMAGES_TO_PDF, Feature.IMAGE_ADJUSTMENT, Feature.IMAGE_SPLIT,
            Feature.SENSITIVE_REDACTION, Feature.ADD_WATERMARK ->
                mime.startsWith("image/") || extension in IMAGE_EXTENSIONS
            Feature.PDF_TO_IMAGES -> mime == "application/pdf" || extension == "pdf"
            Feature.VIDEO_TO_GIF -> mime.startsWith("video/") || extension in VIDEO_EXTENSIONS
            Feature.DOWNLOAD_TWITTER_VIDEO, Feature.DOWNLOAD_TWITTER_IMAGES -> false
            Feature.COPY_LOCATION -> true // Content validation is performed by the metadata engine.
        }
    }

    companion object {
        private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "heic", "heif", "gif", "bmp")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "mov", "webm", "m4v")
        private const val ESTIMATE_DELAY_MS = 300L
        /** Long enough to show an over-limit error for any pasted text, short enough to stay responsive. */
        private const val MAX_WATERMARK_FIELD_LENGTH = 500
        /** Back and reset cancel the work behind these screens rather than leave them. */
        private val ANIMATION_SCREENS = setOf(AppScreen.CROP_ANIMATION, AppScreen.SPLIT_ANIMATION, AppScreen.MERGE_ANIMATION)
    }
}
