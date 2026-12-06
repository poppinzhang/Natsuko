package com.poppinzhang.natsuko

import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.data.twitter.TwitterDownloadScope
import com.poppinzhang.natsuko.data.twitter.TwitterStatusLink
import com.poppinzhang.natsuko.data.twitter.TwitterVideo
import com.poppinzhang.natsuko.data.twitter.TwitterVideoSelection
import com.poppinzhang.natsuko.data.twitter.TwitterVideoSource
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.SavedOutput
import com.poppinzhang.natsuko.processing.DownloadTwitterVideoProcessor
import com.poppinzhang.natsuko.ui.AppScreen
import com.poppinzhang.natsuko.ui.NatsukoApp
import com.poppinzhang.natsuko.ui.NatsukoUiState
import com.poppinzhang.natsuko.ui.NatsukoViewModel
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Network responses are deterministic; storage publishing and FFmpeg conversion are real. */
@RunWith(AndroidJUnit4::class)
class TwitterDownloadWorkflowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = OutputStoragePreferences(context)
    private val store = ViewModelStore()
    private val viewModels = mutableListOf<NatsukoViewModel>()
    private val outputs = ConcurrentLinkedQueue<OutputArtifact>()
    private val downloadCalls = AtomicInteger()
    private lateinit var originalSettings: OutputStorageSettings

    @Before
    fun disablePublicCopies() {
        originalSettings = preferences.read()
        preferences.setEnabled(false)
        preferences.setDirectory(null)
    }

    @After
    fun cleanUp() = runBlocking {
        try {
            viewModels.forEach { viewModel ->
                viewModel.cancelProcessing()
                val state = awaitState(viewModel) { !it.isProcessing && !it.isSavingToUserStorage }
                outputs.addAll(state.outcome?.outputs.orEmpty())
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            outputs.mapNotNull { it.userStorage?.uri }.distinct().forEach { uri ->
                context.contentResolver.delete(uri, null, null)
            }
            outputs.map { it.file }.distinct().forEach { file ->
                file.delete()
                file.parentFile?.delete()
            }
            preferences.setDirectory(originalSettings.treeUri, originalSettings.directoryLabel)
            preferences.setEnabled(originalSettings.enabled)
        }
    }

    @Test
    fun homeOpensLinkInputAndInvalidLinksNeverReachDownloader() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }

        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag("home-download-twitter"))
        composeRule.onNodeWithTag("home-download-twitter").performClick()

        assertEquals(AppScreen.TWITTER_DOWNLOAD, viewModel.state.value.screen)
        composeRule.onNodeWithTag("twitter-link-input").assertIsDisplayed()
        assertTrue(viewModel.state.value.inputs.isEmpty())
        for (link in listOf("", "https://example.com/user/status/123", "https://x.com/user", "not a link")) {
            viewModel.dismissError()
            viewModel.updateTwitterLink(link)
            viewModel.downloadTwitterVideo()
            val rejected = awaitState(viewModel) { it.errorMessage != null }
            assertEquals(AppScreen.TWITTER_DOWNLOAD, rejected.screen)
            assertFalse(rejected.isProcessing)
            assertNull(rejected.outcome)
        }
        assertEquals(0, downloadCalls.get())
    }

    @Test
    fun textAndClipDataSharesPrefillLinkWithoutStartingDownload() {
        val text = "看看这个视频 $LINK"
        val intents = listOf(
            shareIntent().putExtra(Intent.EXTRA_TEXT, text),
            shareIntent().apply { clipData = ClipData.newPlainText("Tweet", text) },
            shareIntent().putExtra(Intent.EXTRA_TEXT, text).apply {
                clipData = ClipData.newPlainText("Tweet", text)
            },
        )
        for (intent in intents) {
            val viewModel = newViewModel()

            viewModel.handleShareIntent(intent)

            val state = viewModel.state.value
            assertEquals(AppScreen.TWITTER_DOWNLOAD, state.screen)
            assertEquals(Feature.DOWNLOAD_TWITTER_VIDEO, state.feature)
            assertEquals(text, state.twitterLink)
            assertTrue(state.inputs.isEmpty())
            assertFalse(state.isProcessing)
            assertNull(state.outcome)
            assertNull(state.errorMessage)
        }
        assertEquals(0, downloadCalls.get())
    }

    @Test
    fun unsupportedAndMalformedTextSharesFailWithoutImportingOrDownloading() {
        val intents = listOf(
            shareIntent(),
            shareIntent().putExtra(Intent.EXTRA_TEXT, 42),
            shareIntent().putExtra(Intent.EXTRA_TEXT, "https://example.com/video.mp4"),
            shareIntent().putExtra(Intent.EXTRA_TEXT, "x".repeat(8193)),
            shareIntent().setType("video/mp4").putExtra(Intent.EXTRA_TEXT, LINK),
            shareIntent().setAction(Intent.ACTION_SEND_MULTIPLE).putExtra(Intent.EXTRA_TEXT, LINK),
            shareIntent().setAction(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_TEXT, LINK),
            shareIntent().apply { clipData = ClipData.newRawUri("Tweet", Uri.parse(LINK)) },
        )
        for (intent in intents) {
            val viewModel = newViewModel()

            viewModel.handleShareIntent(intent)

            val state = viewModel.state.value
            assertEquals(AppScreen.HOME, state.screen)
            assertFalse(state.errorMessage?.resolve(context).isNullOrBlank())
            assertFalse(state.isProcessing)
            assertTrue(state.inputs.isEmpty())
            assertNull(state.outcome)
        }
        assertEquals(0, downloadCalls.get())
    }

    @Test
    fun shareTargetIsExportedOnlyForSinglePlainTextShares() {
        val manager = context.packageManager
        val flags = PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            for (mimeType in listOf("text/plain", "image/png", "video/mp4", "application/pdf")) {
                val matches = manager.queryIntentActivities(
                    Intent(action).setType(mimeType).setPackage(context.packageName),
                    flags,
                )
                val alias = matches.singleOrNull { it.activityInfo.name == SHARE_COMPONENT }
                if (action == Intent.ACTION_SEND && mimeType == "text/plain") {
                    assertNotNull(alias)
                    assertTrue(alias!!.activityInfo.exported)
                    assertEquals("com.poppinzhang.natsuko.MainActivity", alias.activityInfo.targetActivity)
                } else {
                    assertNull("Unexpected Twitter target for $action and $mimeType", alias)
                }
            }
        }
    }

    @Test
    fun resultSwitchPublishesPrivateVideoAndAutomaticallySavesNextDownload() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val first = download(viewModel).outcome!!.outputs.single()
        val picturesRoot = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: File(context.filesDir, Environment.DIRECTORY_PICTURES)
        assertTrue(first.file.canonicalPath.startsWith(picturesRoot.canonicalPath + File.separator))
        assertTrue(first.file.isFile)
        assertNull(first.userStorage)

        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("result-user-storage-switch"))
        composeRule.onNodeWithTag("result-user-storage-switch").assertIsOff().performClick()
        val saved = awaitPublicCopy(viewModel)

        assertTrue(preferences.read().enabled)
        assertTrue(saved.storageFailures.isEmpty())
        assertPublicCopy(saved.outcome!!.outputs.single())
        val second = download(viewModel, expectPublicCopy = true)
        assertPublicCopy(second.outcome!!.outputs.single())
        assertTrue(first.file != second.outcome.outputs.single().file)
        assertEquals(2, downloadCalls.get())
    }

    @Test
    fun expiredStoragePermissionPreservesVideoAndCanRetryWithoutDownloadingAgain() = runBlocking {
        preferences.setDirectory(Uri.parse("content://com.android.externalstorage.documents/tree/primary%3ANatsuko-twitter-no-grant"))
        preferences.setEnabled(true)
        val viewModel = newViewModel()
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(LINK)
        viewModel.downloadTwitterVideo()
        val failed = awaitState(viewModel) { !it.isSavingToUserStorage && it.storageFailures.isNotEmpty() }
        outputs.addAll(failed.outcome!!.outputs)
        val original = failed.outcome.outputs.single()

        assertEquals(AppScreen.RESULT, failed.screen)
        assertTrue(original.file.isFile)
        assertNull(original.userStorage)
        viewModel.retryUserStorageSave()
        assertTrue(viewModel.state.value.directoryPickerRequested)
        viewModel.onDirectoryPickerLaunched()
        viewModel.onUserStorageDirectorySelected(null)
        assertTrue(original.file.isFile)

        viewModel.restoreDefaultUserStorageDirectory()
        val retried = awaitPublicCopy(viewModel)

        assertTrue(retried.storageFailures.isEmpty())
        assertEquals(original.file, retried.outcome!!.outputs.single().file)
        assertPublicCopy(retried.outcome.outputs.single())
        assertEquals(1, downloadCalls.get())
    }

    @Test
    fun resultConvertsPrivateVideoWithFfmpegAndRetainsOriginalAndDownloadResults() = runBlocking {
        preferences.setEnabled(true)
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val downloaded = download(viewModel, expectPublicCopy = true)
        val original = downloaded.outcome!!.outputs.single()
        val originalBytes = original.file.readBytes()
        // A public copy may be deleted or lose its grant while the private source remains usable.
        context.contentResolver.delete(original.userStorage!!.uri, null, null)

        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("twitter-convert-gif-0"))
        composeRule.onNodeWithTag("twitter-convert-gif-0").performClick()

        val configured = viewModel.state.value
        assertEquals(AppScreen.CONFIGURE, configured.screen)
        assertEquals(Feature.VIDEO_TO_GIF, configured.feature)
        assertEquals(1, configured.inputs.size)
        assertEquals("content", configured.inputs.single().uri.scheme)
        assertEquals("${context.packageName}.files", configured.inputs.single().uri.authority)
        assertEquals(original.file.name, configured.inputs.single().displayName)
        assertNull(configured.outcome)
        composeRule.onNodeWithText(context.getString(R.string.main_gif_settings)).performScrollTo().assertIsDisplayed()
        viewModel.updateGifWidth(240)
        viewModel.updateGifInterval(200)
        viewModel.process()
        val converted = awaitPublicCopy(viewModel)
        val gif = converted.outcome!!.outputs.single()

        assertEquals("image/gif", gif.mimeType)
        assertTrue(ImageDecoder.decodeDrawable(ImageDecoder.createSource(gif.file)) is AnimatedImageDrawable)
        assertPublicCopy(gif)
        assertArrayEquals(originalBytes, original.file.readBytes())
        assertEquals(1, downloadCalls.get())

        viewModel.back()

        assertEquals(AppScreen.RESULT, viewModel.state.value.screen)
        assertEquals(Feature.DOWNLOAD_TWITTER_VIDEO, viewModel.state.value.feature)
        assertEquals(original.file, viewModel.state.value.outcome!!.outputs.single().file)
    }

    @Test
    fun chainedGifDeleteCheckboxDeletesPrivateAndPublicVideoAndReturnsHome() = runBlocking {
        preferences.setEnabled(true)
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val downloaded = download(viewModel, expectPublicCopy = true)
        val original = downloaded.outcome!!.outputs.single()
        val originalPublicUri = checkNotNull(original.userStorage).uri
        val originalRunDirectory = checkNotNull(original.file.parentFile)
        assertTrue(original.file.isFile)
        assertTrue(mediaStoreExists(originalPublicUri))

        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("twitter-convert-gif-0"))
        composeRule.onNodeWithTag("twitter-convert-gif-0").performClick()

        composeRule.onNodeWithTag("configure-list")
            .performScrollToNode(hasTestTag("delete-original-video-checkbox"))
        composeRule.onNodeWithTag("delete-original-video-checkbox")
            .assertIsDisplayed()
            .assertIsOff()
            .performClick()
            .assertIsOn()
        assertTrue(viewModel.state.value.deleteChainedOriginals)

        viewModel.updateGifWidth(240)
        viewModel.updateGifInterval(200)
        viewModel.process()
        val converted = awaitPublicCopy(viewModel)
        val gif = converted.outcome!!.outputs.single()

        assertEquals("image/gif", gif.mimeType)
        assertTrue(ImageDecoder.decodeDrawable(ImageDecoder.createSource(gif.file)) is AnimatedImageDrawable)
        assertPublicCopy(gif)
        assertEquals(1, converted.deletedOriginalsCount)
        assertTrue(converted.originalDeletionFailures.isEmpty())
        assertFalse(original.file.exists())
        assertFalse(originalRunDirectory.exists())
        assertFalse(mediaStoreExists(originalPublicUri))
        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("result-originals-deleted"))
        composeRule.onNodeWithText(context.getString(R.string.main_original_video_deleted)).assertIsDisplayed()

        // When no original downloaded videos remain, Back returns cleanly to Home instead of an empty result screen.
        viewModel.back()
        assertEquals(AppScreen.HOME, viewModel.state.value.screen)
        assertNull(viewModel.state.value.outcome)
    }

    @Test
    fun multiVideoPartialDeleteKeepsSiblingVideoAndRestoresItOnBack() = runBlocking {
        val viewModel = newViewModel { _, progress -> successfulDownloads(2, progress) }
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val downloaded = download(viewModel)
        val first = downloaded.outcome!!.outputs[0]
        val second = downloaded.outcome.outputs[1]
        val sharedDirectory = checkNotNull(first.file.parentFile)

        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("twitter-convert-gif-0"))
        composeRule.onNodeWithTag("twitter-convert-gif-0").performClick()

        composeRule.onNodeWithTag("configure-list")
            .performScrollToNode(hasTestTag("delete-original-video-checkbox"))
        composeRule.onNodeWithTag("delete-original-video-checkbox").performClick()
        viewModel.updateGifWidth(240)
        viewModel.updateGifInterval(200)
        viewModel.process()
        val converted = awaitOutcome(viewModel)
        assertEquals(1, converted.deletedOriginalsCount)
        assertFalse(first.file.exists())
        assertTrue(second.file.isFile)
        assertTrue(sharedDirectory.isDirectory)

        viewModel.back()

        val restored = viewModel.state.value
        assertEquals(AppScreen.RESULT, restored.screen)
        assertEquals(Feature.DOWNLOAD_TWITTER_VIDEO, restored.feature)
        assertEquals(listOf(second.file), restored.outcome!!.outputs.map { it.file })
    }

    @Test
    fun directVideoToGifAndRepickHideDeleteCheckboxAndKeepOriginal() = runBlocking {
        val localFile = OutputRepository(context).createRunDirectory(Feature.VIDEO_TO_GIF).resolve("local.mp4")
        instrumentation.context.assets.open("video/h264.mp4").use { input ->
            localFile.outputStream().use { output -> input.copyTo(output) }
        }
        outputs.add(OutputArtifact(localFile, "video/mp4", "local"))
        val localUri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", localFile)

        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }

        // Direct Video to GIF from Home never shows the Twitter delete-original checkbox.
        viewModel.acceptSelection(Feature.VIDEO_TO_GIF, listOf(localUri))
        awaitState(viewModel) { it.screen == AppScreen.CONFIGURE && it.feature == Feature.VIDEO_TO_GIF }
        assertFalse(viewModel.state.value.canDeleteChainedOriginals)
        composeRule.onNodeWithTag("delete-original-video-checkbox").assertDoesNotExist()

        // Chaining shows the checkbox, and re-picking a local file hides it and preserves the downloaded video.
        val downloaded = download(viewModel)
        val original = downloaded.outcome!!.outputs.single()
        viewModel.convertDownloadedVideoToGif(original)
        awaitState(viewModel) { it.screen == AppScreen.CONFIGURE && it.canDeleteChainedOriginals }
        viewModel.updateDeleteChainedOriginals(true)
        assertTrue(viewModel.state.value.deleteChainedOriginals)

        viewModel.acceptSelection(Feature.VIDEO_TO_GIF, listOf(localUri))
        val repicked = awaitState(viewModel) {
            it.screen == AppScreen.CONFIGURE && it.inputs.singleOrNull()?.displayName == "local.mp4"
        }
        assertFalse(repicked.canDeleteChainedOriginals)
        assertFalse(repicked.deleteChainedOriginals)
        composeRule.onNodeWithTag("delete-original-video-checkbox").assertDoesNotExist()
        viewModel.updateGifWidth(240)
        viewModel.updateGifInterval(200)
        viewModel.process()
        awaitOutcome(viewModel)

        assertTrue(original.file.isFile)
    }

    @Test
    fun failedAndCancelledGifConversionRetainOriginalVideoEvenWhenDeleteChecked() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val downloaded = download(viewModel)
        val original = downloaded.outcome!!.outputs.single()
        viewModel.convertDownloadedVideoToGif(original)
        awaitState(viewModel) { it.screen == AppScreen.CONFIGURE && it.canDeleteChainedOriginals }
        viewModel.updateDeleteChainedOriginals(true)

        // Cancelling conversion mid-flight leaves the original video intact.
        viewModel.process()
        awaitState(viewModel) { it.isProcessing }
        viewModel.cancelProcessing()
        val cancelled = awaitState(viewModel) { !it.isProcessing }
        assertEquals(AppScreen.CONFIGURE, cancelled.screen)
        assertTrue(cancelled.deleteChainedOriginals)
        assertTrue(original.file.isFile)

        // Corrupting the video so FFmpeg conversion fails also leaves the original video intact.
        original.file.writeText("corrupted video bytes")
        viewModel.process()
        val failed = awaitState(viewModel) { !it.isProcessing && it.errorMessage != null }

        assertEquals(AppScreen.CONFIGURE, failed.screen)
        assertTrue(original.file.isFile)
        viewModel.dismissError()
        viewModel.back()
        assertEquals(AppScreen.RESULT, viewModel.state.value.screen)
        assertEquals(original.file, viewModel.state.value.outcome!!.outputs.single().file)
    }

    @Test
    fun originalDeleteFailureShowsWarningCardWhileKeepingProducedGif() = runBlocking {
        val treeUri = DocumentsContract.buildTreeDocumentUri(StorageTestDocumentsProvider.AUTHORITY, "root")
        val ungrantedDocumentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, "root/DownloadTwitterVideo/locked.mp4")
        lateinit var privateFile: File
        val viewModel = newViewModel { _, progress ->
            val outcome = successfulDownloads(1, progress)
            val base = outcome.outputs.single()
            privateFile = base.file
            // Swap out outputs entry tracked for MediaStore cleanup with ungranted SAF metadata.
            outputs.remove(base)
            outputs.add(base.copy(userStorage = null))
            ProcessingOutcome(
                listOf(
                    base.copy(
                        userStorage = SavedOutput(
                            uri = ungrantedDocumentUri,
                            directoryLabel = "Storage tests/DownloadTwitterVideo",
                            destinationKey = treeUri.toString(),
                        ),
                    ),
                ),
            )
        }
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(LINK)
        viewModel.downloadTwitterVideo()
        val downloaded = awaitState(viewModel) { !it.isProcessing && it.screen == AppScreen.RESULT }
        val original = downloaded.outcome!!.outputs.single()

        viewModel.convertDownloadedVideoToGif(original)
        awaitState(viewModel) { it.screen == AppScreen.CONFIGURE && it.canDeleteChainedOriginals }
        viewModel.updateDeleteChainedOriginals(true)
        viewModel.updateGifWidth(240)
        viewModel.updateGifInterval(200)
        viewModel.process()

        val converted = awaitOutcome(viewModel)
        val gif = converted.outcome!!.outputs.single()
        assertTrue(gif.file.isFile)
        assertFalse(privateFile.exists())
        assertEquals(0, converted.deletedOriginalsCount)
        assertEquals(1, converted.originalDeletionFailures.size)
        composeRule.onNodeWithTag("result-list")
            .performScrollToNode(hasTestTag("result-originals-delete-failures"))
        composeRule.onNodeWithTag("result-originals-delete-failures").assertIsDisplayed()
        composeRule.onNodeWithTag("result-originals-deleted").assertDoesNotExist()
    }

    @Test
    fun failedDownloadCanReturnToInputAndRetryWithEditedLink() = runBlocking {
        val viewModel = newViewModel { _, progress ->
            if (downloadCalls.get() == 1) {
                ProcessingOutcome(emptyList(), listOf(ProcessingFailure(LINK, "推文中没有可下载的视频")))
            } else {
                successfulDownload(progress)
            }
        }
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val failed = download(viewModel)
        assertTrue(failed.outcome!!.outputs.isEmpty())
        assertEquals(1, failed.outcome.failures.size)

        composeRule.onNodeWithTag("twitter-download-again").performClick()
        assertEquals(LINK, viewModel.state.value.twitterLink)
        composeRule.onNodeWithTag("twitter-link-input").performTextReplacement(SECOND_LINK)
        composeRule.onNodeWithTag("twitter-download-start").performClick()
        val retried = awaitOutcome(viewModel)

        assertEquals(SECOND_LINK, retried.twitterLink)
        assertTrue(retried.outcome!!.failures.isEmpty())
        assertTrue(retried.outcome.outputs.single().file.isFile)
        assertEquals(2, downloadCalls.get())
    }

    @Test
    fun activeDownloadBlocksReplacementAndCanBeCancelled() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = AtomicBoolean(false)
        val viewModel = newViewModel { _, progress ->
            progress(1, 10, UiText.Literal("Downloading test video"))
            started.complete(Unit)
            try {
                awaitCancellation()
            } finally {
                cancelled.set(true)
            }
        }
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(LINK)
        viewModel.downloadTwitterVideo()
        withTimeout(10_000) { started.await() }

        viewModel.downloadTwitterVideo()
        viewModel.openSettings()
        viewModel.back()
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(SECOND_LINK)
        viewModel.handleShareIntent(shareIntent().putExtra(Intent.EXTRA_TEXT, SECOND_LINK))

        val busy = viewModel.state.value
        assertTrue(busy.isProcessing)
        assertEquals(AppScreen.TWITTER_DOWNLOAD, busy.screen)
        assertEquals(LINK, busy.twitterLink)
        assertEquals(1, downloadCalls.get())
        assertEquals(1, busy.progress.completed)
        viewModel.cancelProcessing()
        val stopped = awaitState(viewModel) { !it.isProcessing }

        assertTrue(cancelled.get())
        assertEquals(LINK, stopped.twitterLink)
        assertNull(stopped.outcome)
    }

    @Test
    fun cancellingCompletedDownloadBeforeResultPublicationRemovesUnpublishedFiles() = runBlocking {
        val cancelledOutput = CompletableDeferred<OutputArtifact>()
        lateinit var viewModel: NatsukoViewModel
        viewModel = newViewModel { _, progress ->
            val outcome = successfulDownload(progress)
            val artifact = outcome.outputs.single()
            assertTrue(artifact.file.isFile)
            // Cancel after the file is complete but before withContext can deliver its result.
            // Do not suspend or report progress after cancellation: return the completed outcome.
            viewModel.cancelProcessing()
            cancelledOutput.complete(artifact)
            outcome
        }
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(LINK)
        viewModel.downloadTwitterVideo()
        val artifact = withTimeout(10_000) { cancelledOutput.await() }

        val stopped = awaitState(viewModel) { !it.isProcessing }

        assertFalse(artifact.file.exists())
        assertFalse(checkNotNull(artifact.file.parentFile).exists())
        assertNull(stopped.outcome)
        assertEquals(AppScreen.TWITTER_DOWNLOAD, stopped.screen)
        assertEquals(1, downloadCalls.get())
    }

    @Test
    fun videoLinkWaitsForChoiceAndDownloadsOnlyItsOriginalMediaPosition() = runBlocking {
        // The first attachment is a photo, so /video/3 is the second video.
        val fixture = newProcessorViewModel(listOf(2, 3))
        val viewModel = fixture.viewModel
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        viewModel.openTwitterDownload()
        composeRule.onNodeWithTag("twitter-link-input").performTextReplacement("$LINK/video/3")
        composeRule.onNodeWithTag("twitter-download-start").performClick()

        val waiting = awaitVideoSelection(viewModel)
        assertEquals(3, waiting.twitterVideoSelection!!.mediaIndex)
        assertEquals(2, waiting.twitterVideoSelection.videoCount)
        assertTrue(waiting.isProcessing)
        assertTrue(fixture.downloadedMedia.isEmpty())
        assertNull(waiting.outcome)
        composeRule.onNodeWithTag("twitter-selection-dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("twitter-selection-current").performClick()

        val result = awaitOutcome(viewModel)
        assertEquals(listOf(3), fixture.downloadedMedia.toList())
        assertEquals("twitter_1234567890123456789_2.mp4", result.outcome!!.outputs.single().file.name)
        assertTrue(result.outcome.failures.isEmpty())
        assertEquals(1, fixture.resolveCalls.get())
        assertNull(result.twitterVideoSelection)
    }

    @Test
    fun videoShareRetainsSelectorAndAllowsDownloadingAllVideos() = runBlocking {
        val fixture = newProcessorViewModel(listOf(1, 2))
        val viewModel = fixture.viewModel
        val shared = "看看这个视频 $LINK/video/2?s=20"
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }

        viewModel.handleShareIntent(shareIntent().apply {
            clipData = ClipData.newPlainText("Video", shared)
        })

        assertEquals(shared, viewModel.state.value.twitterLink)
        assertFalse(viewModel.state.value.isProcessing)
        assertEquals(0, fixture.resolveCalls.get())
        composeRule.onNodeWithTag("twitter-download-start").performClick()
        assertEquals(2, awaitVideoSelection(viewModel).twitterVideoSelection!!.mediaIndex)
        assertTrue(fixture.downloadedMedia.isEmpty())
        composeRule.onNodeWithTag("twitter-selection-all").performClick()

        val result = awaitOutcome(viewModel)
        assertEquals(listOf(1, 2), fixture.downloadedMedia.toList())
        assertEquals(
            listOf("twitter_1234567890123456789_1.mp4", "twitter_1234567890123456789_2.mp4"),
            result.outcome!!.outputs.map { it.file.name },
        )
        assertEquals(1, fixture.resolveCalls.get())
        assertNull(result.twitterVideoSelection)
    }

    @Test
    fun cancellingVideoChoicePreservesLinkAndRetryNeedsANewChoice() = runBlocking {
        val fixture = newProcessorViewModel(listOf(1, 2))
        val viewModel = fixture.viewModel
        val link = "$LINK/video/2"
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(link)
        viewModel.downloadTwitterVideo()
        awaitVideoSelection(viewModel)

        // Pending selection is still part of processing and cannot be replaced by editing.
        viewModel.updateTwitterLink(SECOND_LINK)
        viewModel.downloadTwitterVideo()
        assertEquals(link, viewModel.state.value.twitterLink)
        assertEquals(1, fixture.resolveCalls.get())
        composeRule.onNodeWithTag("twitter-selection-cancel").performClick()

        val cancelled = awaitState(viewModel) { !it.isProcessing }
        assertEquals(AppScreen.TWITTER_DOWNLOAD, cancelled.screen)
        assertEquals(link, cancelled.twitterLink)
        assertNull(cancelled.twitterVideoSelection)
        assertNull(cancelled.outcome)
        assertNull(cancelled.errorMessage)
        assertTrue(fixture.downloadedMedia.isEmpty())
        composeRule.onNodeWithTag("twitter-selection-dialog").assertDoesNotExist()

        composeRule.onNodeWithTag("twitter-download-start").performClick()
        awaitVideoSelection(viewModel)
        assertEquals(2, fixture.resolveCalls.get())
        assertTrue(fixture.downloadedMedia.isEmpty())
        composeRule.onNodeWithTag("twitter-selection-current").performClick()
        awaitOutcome(viewModel)
        assertEquals(listOf(2), fixture.downloadedMedia.toList())
    }

    @Test
    fun rebuildingCompositionKeepsPendingVideoChoiceWithoutResolvingAgain() = runBlocking {
        val fixture = newProcessorViewModel(listOf(1, 2))
        val viewModel = fixture.viewModel
        val generation = mutableIntStateOf(0)
        composeRule.setContent {
            key(generation.intValue) { NatsukoTheme { NatsukoApp(viewModel) } }
        }
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink("$LINK/video/2")
        viewModel.downloadTwitterVideo()
        val choice = awaitVideoSelection(viewModel).twitterVideoSelection

        composeRule.runOnIdle { generation.intValue++ }

        composeRule.onNodeWithTag("twitter-selection-dialog").assertIsDisplayed()
        assertEquals(choice, viewModel.state.value.twitterVideoSelection)
        assertEquals(1, fixture.resolveCalls.get())
        assertTrue(fixture.downloadedMedia.isEmpty())
        composeRule.onNodeWithTag("twitter-selection-current").performClick()
        awaitOutcome(viewModel)
        assertEquals(listOf(2), fixture.downloadedMedia.toList())
    }

    @Test
    fun ordinaryPostAndSingleVideoCompleteWithoutSelection() = runBlocking {
        for ((link, media) in listOf(LINK to listOf(1, 2), "$LINK/video/2" to listOf(2))) {
            val fixture = newProcessorViewModel(media)
            fixture.viewModel.openTwitterDownload()
            fixture.viewModel.updateTwitterLink(link)
            fixture.viewModel.downloadTwitterVideo()

            val state = awaitState(fixture.viewModel) {
                it.twitterVideoSelection != null || (!it.isProcessing && (it.outcome != null || it.errorMessage != null))
            }

            assertNull(state.twitterVideoSelection)
            assertNull(state.errorMessage)
            assertEquals(AppScreen.RESULT, state.screen)
            assertEquals(media, fixture.downloadedMedia.toList())
            outputs.addAll(state.outcome!!.outputs)
        }
    }

    @Test
    fun invalidVideoPositionReportsErrorWithoutDownloadingAnotherVideo() = runBlocking {
        val fixture = newProcessorViewModel(listOf(2, 3))
        val viewModel = fixture.viewModel
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        viewModel.openTwitterDownload()
        // Position 1 is a photo, rather than the first item in the filtered video list.
        viewModel.updateTwitterLink("$LINK/video/1")
        viewModel.downloadTwitterVideo()

        val failed = awaitState(viewModel) { !it.isProcessing && it.errorMessage != null }

        assertEquals(AppScreen.TWITTER_DOWNLOAD, failed.screen)
        assertNull(failed.twitterVideoSelection)
        assertNull(failed.outcome)
        assertTrue(fixture.downloadedMedia.isEmpty())
        composeRule.onNodeWithTag("twitter-selection-dialog").assertDoesNotExist()
    }

    private fun newViewModel(
        download: suspend (String, (Int, Int, UiText) -> Unit) -> ProcessingOutcome =
            { _, progress -> successfulDownload(progress) },
    ): NatsukoViewModel = newScopedViewModel { link, _, progress -> download(link, progress) }

    private fun newScopedViewModel(
        download: suspend (String, suspend (TwitterVideoSelection) -> TwitterDownloadScope, (Int, Int, UiText) -> Unit) -> ProcessingOutcome,
    ): NatsukoViewModel {
        lateinit var viewModel: NatsukoViewModel
        instrumentation.runOnMainSync {
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    NatsukoViewModel(context.applicationContext as Application) { link, chooseScope, progress ->
                        downloadCalls.incrementAndGet()
                        download(link, chooseScope, progress)
                    } as T
            }
            viewModel = ViewModelProvider(store, factory)["twitter-workflow-${viewModels.size}", NatsukoViewModel::class.java]
        }
        viewModels += viewModel
        return viewModel
    }

    private data class ScopeFixture(
        val viewModel: NatsukoViewModel,
        val resolveCalls: AtomicInteger,
        val downloadedMedia: ConcurrentLinkedQueue<Int>,
    )

    private fun newProcessorViewModel(mediaIndices: List<Int>): ScopeFixture {
        val resolveCalls = AtomicInteger()
        val downloadedMedia = ConcurrentLinkedQueue<Int>()
        val source = object : TwitterVideoSource {
            override suspend fun resolve(link: TwitterStatusLink): List<TwitterVideo> {
                resolveCalls.incrementAndGet()
                assertEquals("1234567890123456789", link.id)
                return mediaIndices.map { index ->
                    TwitterVideo("https://video.twimg.com/test-$index.mp4", false, mediaIndex = index)
                }
            }

            override suspend fun download(video: TwitterVideo, destination: File, onBytes: (Long, Long?) -> Unit) {
                downloadedMedia.add(checkNotNull(video.mediaIndex))
                instrumentation.context.assets.open("video/h264.mp4").use { input ->
                    destination.outputStream().use { output -> input.copyTo(output) }
                }
                onBytes(destination.length(), destination.length())
            }
        }
        val processor = DownloadTwitterVideoProcessor(context, OutputRepository(context), source)
        val viewModel = newScopedViewModel { link, chooseScope, progress ->
            processor.process(link, chooseScope, progress)
        }
        return ScopeFixture(viewModel, resolveCalls, downloadedMedia)
    }

    private suspend fun awaitVideoSelection(viewModel: NatsukoViewModel): NatsukoUiState = awaitState(viewModel) {
        it.twitterVideoSelection != null || it.errorMessage != null
    }.also {
        assertNull(it.errorMessage)
        assertNotNull(it.twitterVideoSelection)
    }

    private fun successfulDownload(progress: (Int, Int, UiText) -> Unit): ProcessingOutcome =
        successfulDownloads(1, progress)

    private fun successfulDownloads(count: Int, progress: (Int, Int, UiText) -> Unit): ProcessingOutcome {
        progress(0, count, UiText.Literal("Downloading test video"))
        val directory = OutputRepository(context).createRunDirectory(Feature.DOWNLOAD_TWITTER_VIDEO)
        val artifacts = (1..count).map { index ->
            val file = directory.resolve("twitter-${UUID.randomUUID()}-$index.mp4")
            instrumentation.context.assets.open("video/h264.mp4").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            OutputArtifact(file, "video/mp4", "推文视频 $index")
        }
        outputs.addAll(artifacts)
        progress(count, count, UiText.Literal("Test download completed"))
        return ProcessingOutcome(artifacts)
    }

    private fun mediaStoreExists(uri: Uri): Boolean = runCatching {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use {
            it.moveToFirst()
        } == true
    }.getOrDefault(false)

    private suspend fun download(
        viewModel: NatsukoViewModel,
        expectPublicCopy: Boolean = false,
    ): NatsukoUiState {
        viewModel.openTwitterDownload()
        viewModel.updateTwitterLink(LINK)
        viewModel.downloadTwitterVideo()
        return if (expectPublicCopy) awaitPublicCopy(viewModel) else awaitOutcome(viewModel)
    }

    private suspend fun awaitOutcome(viewModel: NatsukoViewModel): NatsukoUiState = awaitState(viewModel) {
        !it.isProcessing && !it.isSavingToUserStorage && (it.outcome != null || it.errorMessage != null)
    }.also {
        assertNull(it.errorMessage)
        assertEquals(AppScreen.RESULT, it.screen)
        assertNotNull(it.outcome)
        outputs.addAll(it.outcome!!.outputs)
    }

    private suspend fun awaitPublicCopy(viewModel: NatsukoViewModel): NatsukoUiState = awaitState(viewModel) {
        !it.isProcessing && !it.isSavingToUserStorage &&
            (it.outcome?.outputs?.singleOrNull()?.userStorage != null || it.errorMessage != null || it.storageFailures.isNotEmpty())
    }.also {
        assertNull(it.errorMessage)
        assertTrue(it.storageFailures.isEmpty())
        assertNotNull(it.outcome?.outputs?.singleOrNull()?.userStorage)
        outputs.addAll(it.outcome!!.outputs)
    }

    private suspend fun awaitState(
        viewModel: NatsukoViewModel,
        predicate: (NatsukoUiState) -> Boolean,
    ) = withTimeout(30_000) { viewModel.state.first(predicate) }

    private fun assertPublicCopy(artifact: OutputArtifact) {
        val uri = checkNotNull(artifact.userStorage).uri
        assertEquals("content", uri.scheme)
        assertArrayEquals(
            artifact.file.readBytes(),
            context.contentResolver.openInputStream(uri)!!.use { it.readBytes() },
        )
        context.contentResolver.query(
            uri,
            arrayOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.MIME_TYPE),
            null,
            null,
            null,
        ).use { cursor ->
            assertNotNull(cursor)
            assertTrue(cursor!!.moveToFirst())
            assertTrue(cursor.getString(0).startsWith("${Environment.DIRECTORY_DOWNLOADS}/Natsuko/"))
            assertEquals(0, cursor.getInt(1))
            assertEquals(artifact.mimeType, cursor.getString(2))
        }
    }

    private fun shareIntent() = Intent(Intent.ACTION_SEND)
        .setComponent(ComponentName(context, SHARE_COMPONENT))
        .setType("text/plain")

    companion object {
        private const val SHARE_COMPONENT = "com.poppinzhang.natsuko.share.DownloadTwitterVideoShare"
        private const val LINK = "https://x.com/natsuko/status/1234567890123456789"
        private const val SECOND_LINK = "https://twitter.com/natsuko/status/1234567890123456790"
    }
}
