package com.poppinzhang.natsuko

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.MergeDirection
import com.poppinzhang.natsuko.model.MergeOptions
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.ProcessingProgress
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.processing.ImageMergeProcessor
import com.poppinzhang.natsuko.processing.ImageSize
import com.poppinzhang.natsuko.ui.AppScreen
import com.poppinzhang.natsuko.ui.ImageMergeAnimation
import com.poppinzhang.natsuko.ui.MergeAnimationPhase
import com.poppinzhang.natsuko.ui.MergeAnimationState
import com.poppinzhang.natsuko.ui.MergeMotion
import com.poppinzhang.natsuko.ui.MergeStage
import com.poppinzhang.natsuko.ui.NatsukoApp
import com.poppinzhang.natsuko.ui.NatsukoUiState
import com.poppinzhang.natsuko.ui.NatsukoViewModel
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageMergeWorkflowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val preferences = OutputStoragePreferences(context)
    private val store = ViewModelStore()
    private val viewModels = mutableListOf<NatsukoViewModel>()
    private val fixtures = mutableListOf<File>()
    private val outputs = mutableListOf<OutputArtifact>()
    private val mergeDirectory = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Natsuko/ImageMerge")
    private lateinit var originalSettings: OutputStorageSettings

    @Before
    fun disablePublicCopies() {
        originalSettings = preferences.read()
        preferences.setDirectory(null)
        preferences.setEnabled(false)
    }

    @After
    fun cleanUp() = runBlocking {
        try {
            viewModels.forEach { viewModel ->
                // A test that failed mid-animation leaves a merge waiting for a snap nobody will play;
                // waiting for it would time out here and hide the real failure.
                onMain { viewModel.cancelProcessing() }
                awaitState(viewModel) { !it.isProcessing && !it.isSavingToUserStorage }
                outputs += viewModel.state.value.outcome?.outputs.orEmpty()
            }
        } finally {
            instrumentation.runOnMainSync { store.clear() }
            outputs.map { it.file }.distinct().forEach {
                it.delete()
                it.parentFile?.delete()
            }
            fixtures.forEach { it.delete() }
            preferences.setDirectory(originalSettings.treeUri, originalSettings.directoryLabel)
            preferences.setEnabled(originalSettings.enabled)
        }
    }

    @Test
    fun startPlaysTheAnimationInsteadOfTheProgressDialogThenShowsTheMergedImageUnderTheHeading() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        configure(viewModel, sampleImages())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("merge-preview-canvas").assertIsDisplayed()

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithText(context.getString(R.string.main_start_processing)).performClick()
            // The merge is done, but the result waits until the pieces have snapped together.
            awaitState(viewModel) { it.mergeAnimation?.phase == MergeAnimationPhase.MERGED }
            composeRule.mainClock.advanceTimeBy(MergeMotion.TRANSITION_MS + 100L)
            composeRule.onNodeWithTag("merge-animation-canvas").assertIsDisplayed()
            composeRule.onNodeWithTag("merge-animation-stage").assert(
                hasContentDescription(context.resources.getQuantityString(R.plurals.merge_animation_description, 3, 3)),
            )
            composeRule.onAllNodes(isDialog()).assertCountEquals(0)
            assertEquals(AppScreen.MERGE_ANIMATION, viewModel.state.value.screen)
            assertNull(viewModel.state.value.outcome)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        composeRule.waitUntil(15_000) { viewModel.state.value.screen == AppScreen.RESULT }
        composeRule.waitUntil(10_000) { composeRule.onAllNodesWithTag("merge-result-image").fetchSemanticsNodes().isNotEmpty() }
        composeRule.waitForIdle()
        val heading = composeRule.onNodeWithText(context.getString(R.string.main_processing_complete)).getUnclippedBoundsInRoot()
        val gallery = composeRule.onNodeWithTag("merge-result-gallery").assertIsDisplayed().getUnclippedBoundsInRoot()
        val file = composeRule.onNodeWithText(context.getString(R.string.backend_merged_image)).getUnclippedBoundsInRoot()
        assertTrue("The merged image belongs under the heading", gallery.top >= heading.bottom)
        assertTrue("The file list stays below the merged image", file.top >= gallery.bottom)

        val done = awaitState(viewModel) { it.screen == AppScreen.RESULT && !it.isProcessing }
        assertNull(done.mergeAnimation)
        val merged = BitmapFactory.decodeFile(checkNotNull(done.outcome).outputs.single().file.path)
        assertEquals(90 to 60, merged.width to merged.height)
        assertEquals(Color.RED, merged.getPixel(20, 30))
        assertEquals(Color.GREEN, merged.getPixel(50, 30))
        assertEquals(Color.BLUE, merged.getPixel(75, 30))
        merged.recycle()
    }

    @Test
    fun previewScrolledUnderTheTopBarStaysBehindItWhenTheAnimationTakesOver() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        configure(viewModel, sampleImages())
        composeRule.waitForIdle()
        val list = composeRule.onNodeWithTag("configure-list")
        val edge = list.getUnclippedBoundsInRoot().top
        val shown = composeRule.onNodeWithTag("merge-preview-canvas").getUnclippedBoundsInRoot()
        // Scroll until the list's top edge, where the top bar ends, cuts the preview in half.
        val distance = with(composeRule.density) { ((shown.top + shown.bottom) / 2 - edge).toPx() }
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
        composeRule.waitForIdle()
        val hidden = composeRule.onNodeWithTag("merge-preview-canvas").getUnclippedBoundsInRoot()
        assertTrue("The preview must lie partly under the top bar: $hidden, $edge", hidden.top < edge - 24.dp && hidden.bottom > edge + 24.dp)
        val edgePx = with(composeRule.density) { edge.toPx() }

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithText(context.getString(R.string.main_start_processing)).performClick()
            // The stage travels above both pages. Its first frames must not lift the hidden half of
            // the picture in front of the bar; the edge only withdraws as the page fades.
            repeat(3) { frame ->
                composeRule.mainClock.advanceTimeByFrame()
                val top = firstSampleColorRow(composeRule.onRoot().captureToImage().asAndroidBitmap())
                assertNotNull("Frame $frame must still show the picture", top)
                assertTrue("Frame $frame shows the picture from row $top, in front of the bar that ends at $edgePx", top!! >= edgePx * 0.75f)
            }
            assertEquals(AppScreen.MERGE_ANIMATION, viewModel.state.value.screen)
            composeRule.onNodeWithTag("merge-animation-screen").assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitUntil(15_000) { viewModel.state.value.screen == AppScreen.RESULT }
    }

    @Test
    fun cancelButtonLeavesTheAnimationForTheConfigurationAndDeletesTheUnpublishedMerge() = runBlocking {
        val viewModel = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(viewModel) } }
        val before = mergedFiles()
        configure(viewModel, sampleImages())
        composeRule.waitForIdle()

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.onNodeWithText(context.getString(R.string.main_start_processing)).performClick()
            awaitState(viewModel) { it.mergeAnimation?.phase == MergeAnimationPhase.MERGED }
            composeRule.mainClock.advanceTimeBy(MergeMotion.TRANSITION_MS + 100L)
            assertEquals(1, (mergedFiles() - before).size)
            composeRule.onNodeWithTag("merge-animation-cancel").performClick()
        } finally {
            composeRule.mainClock.autoAdvance = true
        }

        val cancelled = awaitState(viewModel) { !it.isProcessing }
        assertEquals(AppScreen.CONFIGURE, cancelled.screen)
        assertNull(cancelled.mergeAnimation)
        assertNull(cancelled.outcome)
        assertEquals(3, cancelled.inputs.size)
        assertTrue("A cancelled merge must not leave its file behind", (mergedFiles() - before).isEmpty())
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("merge-preview-canvas").assertIsDisplayed()
        composeRule.onAllNodesWithTag("merge-animation-screen").assertCountEquals(0)
        Unit
    }

    @Test
    fun backDuringTheSnapCleansUpAndAStaleRunCannotFinishTheNextMerge() = runBlocking {
        val viewModel = newViewModel()
        val before = mergedFiles()
        configure(viewModel, sampleImages())
        onMain { viewModel.process() }
        val ready = awaitState(viewModel) { it.mergeAnimation?.phase == MergeAnimationPhase.MERGED }
        val cancelledRun = checkNotNull(ready.mergeAnimation).runId
        assertEquals(AppScreen.MERGE_ANIMATION, ready.screen)
        assertNull(ready.outcome)
        assertEquals(1, (mergedFiles() - before).size)

        onMain { viewModel.back() }
        val cancelled = awaitState(viewModel) { !it.isProcessing }
        assertEquals(AppScreen.CONFIGURE, cancelled.screen)
        assertNull(cancelled.mergeAnimation)
        assertTrue((mergedFiles() - before).isEmpty())

        onMain { viewModel.process() }
        val retried = awaitState(viewModel) { it.mergeAnimation?.phase == MergeAnimationPhase.MERGED }
        assertTrue(checkNotNull(retried.mergeAnimation).runId != cancelledRun)
        onMain { viewModel.finishMergeAnimation(cancelledRun) }
        assertEquals(MergeAnimationPhase.MERGED, viewModel.state.value.mergeAnimation?.phase)
        finishMergeAnimation(viewModel)
        val done = awaitState(viewModel) { it.screen == AppScreen.RESULT }
        assertEquals(1, checkNotNull(done.outcome).outputs.size)
    }

    @Test
    fun outlinesKeepMovingUntilTheMergeIsReadyThenThePiecesSnapAndReportOnce() {
        val stage = sampleStage()
        val animation = mutableStateOf(MergeAnimationState(7L))
        val finished = mutableListOf<Long>()
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                NatsukoTheme {
                    ImageMergeAnimation(
                        stage, animation.value, ProcessingProgress(0, 1, text(R.string.backend_merging_images)),
                        onFinished = { finished += it }, onCancel = {},
                    )
                }
            }
            val stageNode = composeRule.onNodeWithTag("merge-animation-stage")
            composeRule.mainClock.advanceTimeBy(MergeMotion.OPEN_MS + MergeMotion.TRACE_MS + 300L)
            val first = stageNode.captureToImage().asAndroidBitmap()
            composeRule.mainClock.advanceTimeBy(300)
            val second = stageNode.captureToImage().asAndroidBitmap()
            assertFalse("The finished outlines stand in for the progress bar and must keep moving", first.sameAs(second))
            assertTrue(finished.isEmpty())
            // TalkBack hears a busy, indeterminate task rather than a silent picture.
            stageNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo.Indeterminate))
            composeRule.onNodeWithText(context.getString(R.string.backend_merging_images)).assertIsDisplayed()

            composeRule.runOnIdle { animation.value = animation.value.copy(phase = MergeAnimationPhase.MERGED) }
            composeRule.mainClock.advanceTimeBy(MergeMotion.SNAP_MS / 2L)
            assertTrue("The snap has to play out before the result page opens", finished.isEmpty())
            composeRule.mainClock.advanceTimeBy(MergeMotion.SNAP_MS / 2L + 100L)
            composeRule.runOnIdle { assertEquals(listOf(7L), finished) }
            stageNode.assert(hasStateDescription(context.getString(R.string.backend_merge_complete)))
            // The outlines are gone and the pieces are at rest: nothing moves any more.
            val settled = stageNode.captureToImage().asAndroidBitmap()
            composeRule.mainClock.advanceTimeBy(300)
            assertTrue(settled.sameAs(stageNode.captureToImage().asAndroidBitmap()))
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun mergeFinishingBeforeThePreviewsLoadReportsAtOnceWithoutASnap() {
        val finished = mutableListOf<Long>()
        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                NatsukoTheme {
                    ImageMergeAnimation(
                        null, MergeAnimationState(3L, MergeAnimationPhase.MERGED),
                        ProcessingProgress(1, 1, text(R.string.backend_merge_complete)),
                        onFinished = { finished += it }, onCancel = {},
                    )
                }
            }
            composeRule.mainClock.advanceTimeBy(50)
            composeRule.runOnIdle { assertEquals(listOf(3L), finished) }
            composeRule.onNodeWithTag("merge-animation-loading").assertIsDisplayed()
            composeRule.onAllNodesWithTag("merge-animation-canvas").assertCountEquals(0)
        } finally {
            composeRule.mainClock.autoAdvance = true
        }
    }

    @Test
    fun undecodableImagesReturnToTheConfigurationWithAnErrorAndNeverSnap() = runBlocking {
        val viewModel = newViewModel()
        val before = mergedFiles()
        val images = listOf(solidImage(40, 30, Color.RED), solidImage(20, 60, Color.GREEN))
        configure(viewModel, images.map(::fixtureUri))
        images.forEach { it.writeText("not an image") }

        val phases = mutableListOf<MergeAnimationPhase?>()
        onMain { viewModel.process() }
        val failed = withTimeout(15_000) {
            viewModel.state.first { state ->
                phases += state.mergeAnimation?.phase
                !state.isProcessing && state.errorMessage != null
            }
        }
        assertEquals(AppScreen.CONFIGURE, failed.screen)
        assertNull(failed.mergeAnimation)
        assertNull(failed.outcome)
        assertEquals(2, failed.inputs.size)
        assertFalse("A failed merge must never be announced as merged", MergeAnimationPhase.MERGED in phases)
        assertTrue((mergedFiles() - before).isEmpty())
    }

    @Test
    fun cancellingWhileThePngIsWrittenAbandonsTheMergeAndLeavesNothingBehind() {
        val before = mergeDirectory.walkTopDown().toSet()
        val inputs = sampleImages().mapIndexed { index, uri -> InputItem(uri, "merge-$index.png", "image/png") }
        var checks = 0
        val failure = runCatching {
            ImageMergeProcessor(context, OutputRepository(context)).processWithMergedInputs(
                inputs, MergeOptions(), onProgress = { _, _, _ -> },
                // Like a cancelled coroutine, the checkpoint keeps throwing once it has started to.
                checkpoint = {
                    checks++
                    throw CancellationException("cancelled")
                },
            )
        }.exceptionOrNull()
        assertTrue("The merge must stop with the cancellation, not a write error: $failure", failure is CancellationException)
        assertTrue("The checkpoint runs while the PNG is being written", checks >= 2)
        assertEquals("Neither the partial PNG nor its run directory may remain", before, mergeDirectory.walkTopDown().toSet())
    }

    @Test
    fun stoppedUiPublishesTheMergeWithoutWaitingForTheSnap() = runBlocking {
        val viewModel = newViewModel()
        configure(viewModel, sampleImages())
        onMain {
            viewModel.setUiStarted(false)
            viewModel.process()
        }
        val result = awaitState(viewModel) { it.screen == AppScreen.RESULT }
        assertFalse(result.isProcessing)
        assertNull(result.mergeAnimation)
        assertEquals(1, checkNotNull(result.outcome).outputs.size)
    }

    @Test
    fun sharedImagesOpenTheConfigurationAndMergeThroughTheSameAnimation() = runBlocking {
        val images = sampleImages()
        val viewModel = newViewModel()
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setComponent(ComponentName(context.packageName, "com.poppinzhang.natsuko.share.ImageMergeShare"))
            .setType("image/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(images))
        onMain { viewModel.handleShareIntent(intent) }
        val configured = awaitState(viewModel) { state ->
            state.screen == AppScreen.CONFIGURE && state.inputs.size == 3 && state.inputs.all { it.uri in state.mergePreviews }
        }
        assertEquals(Feature.IMAGE_MERGE, configured.feature)
        assertEquals(images, configured.inputs.map { it.uri })
        assertTrue(configured.mergePreviews.values.all { it != null })
        val autoProcessed = withTimeoutOrNull(600) { viewModel.state.first { it.isProcessing || it.outcome != null } }
        assertNull("Sharing to image merge opens its configuration first", autoProcessed)

        onMain { viewModel.process() }
        assertEquals(AppScreen.MERGE_ANIMATION, viewModel.state.value.screen)
        assertNotNull(viewModel.state.value.mergeAnimation)
        finishMergeAnimation(viewModel)
        val done = awaitState(viewModel) { it.screen == AppScreen.RESULT }
        assertEquals(1, checkNotNull(done.outcome).outputs.size)
    }

    // Headless ViewModel tests acknowledge the same per-merge callback as the animation composable.
    private suspend fun finishMergeAnimation(viewModel: NatsukoViewModel) {
        val ready = awaitState(viewModel) { it.mergeAnimation?.phase == MergeAnimationPhase.MERGED }
        onMain { viewModel.finishMergeAnimation(checkNotNull(ready.mergeAnimation).runId) }
    }

    /** Opens the merge configuration with a horizontal layout and waits for every preview. */
    private suspend fun configure(viewModel: NatsukoViewModel, uris: List<Uri>): NatsukoUiState {
        onMain { viewModel.acceptSelection(Feature.IMAGE_MERGE, uris) }
        awaitState(viewModel) { it.screen == AppScreen.CONFIGURE && it.inputs.size == uris.size }
        onMain { viewModel.updateMergeDirection(MergeDirection.HORIZONTAL) }
        return awaitState(viewModel) { state -> state.inputs.all { it.uri in state.mergePreviews } }
    }

    private fun sampleImages(): List<Uri> = listOf(
        solidImage(40, 30, Color.RED), solidImage(20, 60, Color.GREEN), solidImage(30, 30, Color.BLUE),
    ).map(::fixtureUri)

    private fun sampleStage(): MergeStage {
        val sizes = listOf(ImageSize(40, 30), ImageSize(20, 60), ImageSize(30, 30))
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE)
        val bitmaps = sizes.mapIndexed { index, size ->
            Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888).apply { eraseColor(colors[index]) }
        }
        return MergeStage(bitmaps, sizes, MergeDirection.HORIZONTAL, spacingPx = 0, fillColor = Color.WHITE)
    }

    /** The first screen row that shows one of the sample images' pure colours. */
    private fun firstSampleColorRow(shot: Bitmap): Int? {
        val pixels = IntArray(shot.width * shot.height)
        shot.getPixels(pixels, 0, shot.width, 0, 0, shot.width, shot.height)
        val index = pixels.indexOfFirst { pixel ->
            val channels = listOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)).sorted()
            channels[2] >= 200 && channels[1] <= 70
        }
        return if (index < 0) null else index / shot.width
    }

    private fun mergedFiles(): Set<File> = mergeDirectory.walkTopDown().filter { it.isFile }.toSet()

    private fun newViewModel(): NatsukoViewModel {
        lateinit var created: NatsukoViewModel
        onMain {
            created = ViewModelProvider(
                store,
                ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application),
            )["merge-${UUID.randomUUID()}", NatsukoViewModel::class.java]
        }
        viewModels += created
        return created
    }

    private fun solidImage(width: Int, height: Int, color: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "Natsuko/MergeTestFixtures").apply { mkdirs() }
        val file = File(directory, "merge-${UUID.randomUUID()}.png").also(fixtures::add)
        file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return file
    }

    private fun fixtureUri(file: File): Uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.files", file)

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private suspend fun awaitState(viewModel: NatsukoViewModel, predicate: (NatsukoUiState) -> Boolean): NatsukoUiState =
        withTimeout(15_000) { viewModel.state.first(predicate) }
}
