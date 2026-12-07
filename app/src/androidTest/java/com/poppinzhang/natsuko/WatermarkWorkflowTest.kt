package com.poppinzhang.natsuko

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.OutputStorageSettings
import com.poppinzhang.natsuko.data.ShareImportParser
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.VisibleWatermarkSpacing
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkPlacement
import com.poppinzhang.natsuko.model.WatermarkType
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.processing.ImageSize
import com.poppinzhang.natsuko.processing.WatermarkProcessor
import com.poppinzhang.natsuko.ui.AppScreen
import com.poppinzhang.natsuko.ui.NatsukoApp
import com.poppinzhang.natsuko.ui.NatsukoUiState
import com.poppinzhang.natsuko.ui.NatsukoViewModel
import com.poppinzhang.natsuko.ui.WatermarkInspectionState
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import java.io.DataInputStream
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class WatermarkWorkflowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val preferences = OutputStoragePreferences(app)
    private val store = ViewModelStore()
    private val viewModels = mutableListOf<NatsukoViewModel>()
    private val fixtures = File(app.filesDir, "watermark-test-${UUID.randomUUID()}")
    private val outputs = mutableListOf<File>()
    private val processor = WatermarkProcessor(app, OutputRepository(app))
    private lateinit var originalSettings: OutputStorageSettings

    @Before
    fun setUp() {
        fixtures.mkdirs()
        originalSettings = preferences.read()
        preferences.setDirectory(null)
        preferences.setEnabled(false)
    }

    @After
    fun tearDown(): Unit = runBlocking {
        try {
            for (viewModel in viewModels) {
                awaitState(viewModel) { !it.isProcessing && !it.isSavingToUserStorage }
                outputs += viewModel.state.value.outcome?.outputs.orEmpty().map { it.file }
            }
        } finally {
            onMain { store.clear() }
            outputs.distinct().forEach {
                it.delete()
                it.parentFile?.delete()
            }
            fixtures.deleteRecursively()
            preferences.setDirectory(originalSettings.treeUri, originalSettings.directoryLabel)
            preferences.setEnabled(originalSettings.enabled)
        }
    }

    @Test
    fun shareTargetAcceptsOneOrSeveralImagesAndNothingElse() {
        val packageManager = app.packageManager
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            for (type in listOf("image/png", "image/jpeg", "image/*")) {
                val share = Intent(action).setPackage(app.packageName).setType(type)
                val target = packageManager.queryIntentActivities(share, PackageManager.MATCH_DEFAULT_ONLY)
                    .singleOrNull { it.activityInfo.name == ALIAS }
                assertNotNull("$action $type", target)
                assertEquals(R.string.share_add_watermark, target!!.activityInfo.labelRes)
                assertEquals(Feature.ADD_WATERMARK, ShareImportParser.feature(share.setComponent(ComponentName(app, ALIAS))))
            }
        }
        for (type in listOf("text/plain", "application/pdf", "video/mp4")) {
            val share = Intent(Intent.ACTION_SEND).setPackage(app.packageName).setType(type)
            assertTrue(type, packageManager.queryIntentActivities(share, PackageManager.MATCH_DEFAULT_ONLY).none { it.activityInfo.name == ALIAS })
        }
    }

    @Test
    fun sharedImagesOpenTheConfigurationWithAReducedPreviewAndWaitForText() = runBlocking {
        val photo = jpeg("photo.jpg", 2400, 1200)
        val single = newViewModel()
        onMain { single.handleShareIntent(share(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri(photo))) }
        val opened = awaitPreview(single)
        assertEquals(AppScreen.WATERMARK_CONFIGURE, opened.screen)
        assertEquals(Feature.ADD_WATERMARK, opened.feature)
        assertEquals(listOf(uri(photo)), opened.inputs.map { it.uri })
        assertEquals(ImageSize(2400, 1200), opened.watermarkPreviewSourceSize)
        val preview = checkNotNull(opened.watermarkPreviewBitmap)
        assertEquals(WatermarkProcessor.PREVIEW_MAX_EDGE to WatermarkProcessor.PREVIEW_MAX_EDGE / 2, preview.width to preview.height)
        assertEquals(WatermarkOptions(), opened.watermarkOptions)
        assertNull(opened.errorMessage)
        val started = withTimeoutOrNull(800) { single.state.first { it.isProcessing || it.outcome != null } }
        assertNull("A shared image must wait for the watermark text", started)

        val first = png("first.png", 320, 240)
        val second = png("second.png", 240, 320)
        val notes = File(fixtures, "notes.txt").apply { writeText("not an image") }
        val batch = newViewModel()
        onMain {
            batch.handleShareIntent(
                share(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(
                    Intent.EXTRA_STREAM,
                    arrayListOf(uri(first), uri(second), uri(first), uri(notes)),
                ),
            )
        }
        val configured = awaitPreview(batch)
        assertEquals(AppScreen.WATERMARK_CONFIGURE, configured.screen)
        assertEquals(listOf(uri(first), uri(second)), configured.inputs.map { it.uri })
        assertEquals(listOf("first.png", "second.png"), configured.inputs.map { it.displayName })
        assertEquals(0, configured.watermarkPreviewIndex)
        assertEquals(ImageSize(320, 240), configured.watermarkPreviewSourceSize)
        assertEquals(text(R.string.backend_files_skipped, 1), configured.errorMessage)

        val nothing = newViewModel()
        onMain {
            nothing.handleShareIntent(share(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri(notes)))
        }
        val rejected = awaitState(nothing) { it.errorMessage != null }
        assertEquals(text(R.string.backend_feature_no_valid_files, text(R.string.feature_add_watermark)), rejected.errorMessage)
        assertEquals(AppScreen.HOME, rejected.screen)
    }

    @Test
    fun previewAndExportFollowTheImagesExifOrientation() = runBlocking {
        val rotated = jpeg("rotated.jpg", 300, 200)
        ExifInterface(rotated.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val model = newViewModel()
        val opened = open(model, rotated)
        assertEquals(ImageSize(200, 300), opened.watermarkPreviewSourceSize)
        assertEquals(200 to 300, opened.watermarkPreviewBitmap!!.width to opened.watermarkPreviewBitmap!!.height)

        onMain {
            model.updateWatermarkText("Natsuko")
            model.process()
        }
        val output = awaitResult(model).outputs.single().file
        decode(output).use { assertEquals(200 to 300, it.width to it.height) }
    }

    @Test
    fun visibleWatermarkExportsLosslessPngsForOneImageAndABatch() = runBlocking {
        val black = png("black.png", 320, 240) { _, _ -> Color.BLACK }
        val single = newViewModel()
        open(single, black)
        onMain {
            single.updateWatermarkText("  Natsuko  ")
            single.updateWatermarkPlacement(WatermarkPlacement.CENTER)
            single.updateWatermarkColor(Color.WHITE)
            single.updateWatermarkOpacity(100)
            single.updateWatermarkSize(WatermarkOptions.MAX_SIZE_PERCENT)
            single.process()
        }
        val marked = awaitResult(single)
        assertTrue(marked.failures.isEmpty())
        val output = marked.outputs.single()
        assertEquals("image/png", output.mimeType)
        assertEquals(UiText.Literal("black.png"), output.label)
        assertEquals("1_black_watermarked.png", output.file.name)
        assertPng(output.file)
        decode(output.file).use { result ->
            assertEquals(320 to 240, result.width to result.height)
            val changed = changedBounds(result) { it != Color.BLACK }
            assertNotNull("The centred mark was not drawn", changed)
            // Only the middle of the picture changes; every other pixel is kept exactly.
            assertTrue(changed!!.left > 0 && changed.top > 0 && changed.right < 319 && changed.bottom < 239)
            assertTrue(abs(changed.centerX() - 160) <= 16 && abs(changed.centerY() - 120) <= 16)
            assertTrue(countPixels(result) { Color.red(it) > 200 && Color.green(it) > 200 && Color.blue(it) > 200 } > 50)
        }

        val gradient = png("gradient.png", 360, 270)
        val gray = jpeg("gray.jpg", 300, 420) { _, _ -> Color.rgb(128, 128, 128) }
        val batch = newViewModel()
        open(batch, gradient, gray)
        onMain {
            batch.updateWatermarkText("Natsuko · 夏子")
            batch.updateWatermarkSpacing(VisibleWatermarkSpacing.COMPACT)
            batch.process()
        }
        val tiled = awaitResult(batch)
        assertTrue(tiled.failures.isEmpty())
        assertEquals(listOf("1_gradient_watermarked.png", "2_gray_watermarked.png"), tiled.outputs.map { it.file.name })
        for ((source, result) in listOf(gradient, gray).zip(tiled.outputs)) {
            assertPng(result.file)
            decode(source).use { original ->
                decode(result.file).use { exported ->
                    assertEquals(original.width to original.height, exported.width to exported.height)
                    val total = original.width * original.height
                    val changed = countDifferences(original, exported, tolerance = 8)
                    // Tiles cover the whole image, with untouched space between them.
                    assertTrue("$source: $changed of $total changed", changed > total / 100 && changed < total * 4 / 5)
                    if (source == gradient) {
                        assertTrue("PNG pixels outside the mark must be kept exactly", total - countDifferences(original, exported, 0) > total / 5)
                    }
                }
            }
        }
    }

    @Test
    fun invisibleWatermarkRoundTripsThroughExportInspectionAndJpegRecompression() = runBlocking {
        val photo = texturedPng("photo.png", 512, 384, seed = 7)
        val texts = listOf(
            "Natsuko 2026",
            "夏子的隐形水印",
            "🌻 Natsuko ✨",
            "Natsuko · 広瀬ナツ子 · 夏子的长帧隐水印 🌻",
        )
        assertTrue(texts.last().toByteArray().size in 23..WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
        for (watermark in texts) {
            val options = WatermarkOptions(type = WatermarkType.INVISIBLE, text = watermark)
            val marked = processor.process(listOf(input(photo)), options) { _, _, _ -> }.also(::keep).outputs.single().file
            decode(photo).use { original ->
                decode(marked).use { exported ->
                    assertEquals(original.width to original.height, exported.width to exported.height)
                    assertTrue("$watermark is visible", meanAbsoluteDifference(original, exported) < 3.0)
                }
            }
            assertEquals(watermark, processor.extractInvisibleWatermark(uri(marked)).text)
            val recompressed = reencodeJpeg(marked, quality = 85)
            val survived = processor.extractInvisibleWatermark(uri(recompressed))
            assertTrue("$watermark did not survive JPEG quality 85", survived.found)
            assertEquals(watermark, survived.text)
        }

        val second = texturedJpeg("second.jpg", 400, 300, seed = 11)
        val model = newViewModel()
        open(model, photo, second)
        val watermark = "Natsuko 夏子 🌻"
        onMain {
            model.updateWatermarkType(WatermarkType.INVISIBLE)
            model.updateWatermarkText(watermark)
            model.updateWatermarkStrength(InvisibleWatermarkStrength.HIGH)
            model.process()
        }
        val batch = awaitResult(model)
        assertTrue(batch.failures.isEmpty())
        assertEquals(listOf("1_photo_watermarked.png", "2_second_watermarked.png"), batch.outputs.map { it.file.name })
        for (output in batch.outputs) {
            assertPng(output.file)
            assertEquals(watermark, processor.extractInvisibleWatermark(uri(output.file)).text)
        }

        // The configuration page reads the exported files back offline.
        val inspector = newViewModel()
        open(inspector, *batch.outputs.map { it.file }.toTypedArray())
        onMain { inspector.inspectCurrentWatermark() }
        assertEquals(
            WatermarkInspectionState.Found("1_photo_watermarked.png", watermark),
            awaitState(inspector) { it.watermarkInspection is WatermarkInspectionState.Found }.watermarkInspection,
        )
        onMain { inspector.selectWatermarkPreview(1) }
        assertEquals(WatermarkInspectionState.Idle, inspector.state.value.watermarkInspection)
        awaitPreview(inspector)
        onMain { inspector.inspectCurrentWatermark() }
        assertEquals(
            WatermarkInspectionState.Found("2_second_watermarked.png", watermark),
            awaitState(inspector) { it.watermarkInspection !is WatermarkInspectionState.Scanning }.watermarkInspection,
        )
        onMain { inspector.dismissWatermarkInspection() }
        assertEquals(WatermarkInspectionState.Idle, inspector.state.value.watermarkInspection)
        assertNull(inspector.state.value.outcome)
    }

    @Test
    fun failuresStayWithTheirFilesAndInvalidTextIsRejectedBeforeProcessing() = runBlocking {
        val good = png("good.png", 300, 200)
        val corrupt = File(fixtures, "corrupt.png").apply { writeBytes(Random(3).nextBytes(512)) }
        val animated = File(fixtures, "animated.gif").apply {
            writeBytes(instrumentation.context.assets.open("video/sample.gif").use { it.readBytes() })
        }
        val photo = jpeg("photo.jpg", 280, 180)
        val model = newViewModel()
        open(model, good, corrupt, animated, photo)

        // Text problems are reported before any file is written.
        onMain {
            model.updateWatermarkText("   ")
            model.process()
        }
        assertRejected(model, text(R.string.backend_watermark_empty_text))
        onMain {
            model.updateWatermarkText("x".repeat(WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH + 1))
            model.process()
        }
        assertRejected(model, text(R.string.backend_watermark_visible_text_too_long, WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH))
        onMain {
            model.updateWatermarkType(WatermarkType.INVISIBLE)
            model.updateWatermarkText("水".repeat(22))
            model.process()
        }
        assertRejected(model, text(R.string.backend_watermark_invisible_text_too_long, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES))
        // Extreme pastes are cut, but stay long enough to show the field's error.
        onMain { model.updateWatermarkText("y".repeat(5_000)) }
        assertEquals(500, model.state.value.watermarkOptions.text.length)

        // Undecodable and animated images have no preview, and inspection explains why.
        onMain { model.inspectCurrentWatermark() }
        assertEquals(
            WatermarkInspectionState.NotFound("good.png"),
            awaitState(model) { it.watermarkInspection !is WatermarkInspectionState.Scanning }.watermarkInspection,
        )
        val expectedInspection = mapOf(
            1 to WatermarkInspectionState.Failed("corrupt.png", text(R.string.backend_watermark_inspect_failed)),
            2 to WatermarkInspectionState.Failed("animated.gif", text(R.string.backend_watermark_animated)),
        )
        for ((index, expected) in expectedInspection) {
            onMain { model.selectWatermarkPreview(index) }
            val preview = awaitPreview(model)
            assertEquals(index, preview.watermarkPreviewIndex)
            assertNull(preview.watermarkPreviewBitmap)
            assertNull(preview.watermarkPreviewSourceSize)
            onMain { model.inspectCurrentWatermark() }
            assertEquals(expected, awaitState(model) { it.watermarkInspection !is WatermarkInspectionState.Scanning }.watermarkInspection)
            onMain { model.dismissWatermarkInspection() }
        }

        // A batch continues past the files that cannot be watermarked.
        onMain {
            model.updateWatermarkType(WatermarkType.VISIBLE)
            model.updateWatermarkText("Natsuko")
            model.process()
        }
        val outcome = awaitResult(model)
        assertEquals(listOf("1_good_watermarked.png", "4_photo_watermarked.png"), outcome.outputs.map { it.file.name })
        assertEquals(
            listOf(
                ProcessingFailure("corrupt.png", text(R.string.backend_image_invalid)),
                ProcessingFailure("animated.gif", text(R.string.backend_watermark_animated)),
            ),
            outcome.failures,
        )
        outcome.outputs.forEach { assertPng(it.file) }

        // An invisible watermark needs room for every coded bit.
        val tiny = png("tiny.png", 64, 64)
        val roomy = texturedPng("roomy.png", 256, 256, seed = 5)
        val invisible = processor.process(
            listOf(input(tiny), input(roomy)),
            WatermarkOptions(type = WatermarkType.INVISIBLE, text = "Natsuko"),
        ) { _, _, _ -> }.also(::keep)
        assertEquals(listOf("2_roomy_watermarked.png"), invisible.outputs.map { it.file.name })
        assertEquals(listOf(ProcessingFailure("tiny.png", text(R.string.backend_watermark_image_too_small, 160, 160))), invisible.failures)
        val longText = processor.process(
            listOf(input(png("short.png", 200, 200))),
            WatermarkOptions(type = WatermarkType.INVISIBLE, text = "Natsuko invisible watermark text"),
        ) { _, _, _ -> }.also(::keep)
        assertTrue(longText.outputs.isEmpty())
        assertEquals(text(R.string.backend_watermark_image_too_small, 256, 256), longText.failures.single().reason)

        // A mostly transparent image reports insufficient opaque area instead of tiny dimensions.
        val mostlyTransparent = png("sticker.png", 320, 320) { x, y ->
            if (x < 64 && y < 64) Color.GRAY else Color.TRANSPARENT
        }
        val transparentFailure = processor.process(
            listOf(input(mostlyTransparent)),
            WatermarkOptions(type = WatermarkType.INVISIBLE, text = "Natsuko"),
        ) { _, _, _ -> }.also(::keep)
        assertTrue(transparentFailure.outputs.isEmpty())
        assertEquals(text(R.string.backend_watermark_insufficient_opaque_area), transparentFailure.failures.single().reason)

        // An ordinary image reports that nothing was found.
        assertFalse(processor.extractInvisibleWatermark(uri(texturedPng("plain.png", 512, 384, seed = 9))).found)
    }

    @Test
    fun multilineVisibleWatermarkAndLongEmojiFilenamesAndCancellationCleanupWork() {
        val sample = png("sample.png", 360, 240) { _, _ -> Color.BLACK }
        val longEmojiName = "🌸".repeat(40) + ".png"
        val multiLineOutcome = processor.process(
            listOf(InputItem(uri(sample), longEmojiName, "image/png")),
            WatermarkOptions(
                type = WatermarkType.VISIBLE,
                text = "Natsuko\n夏子 2026",
                visible = com.poppinzhang.natsuko.model.VisibleWatermarkOptions(
                    placement = WatermarkPlacement.CENTER,
                    color = Color.WHITE,
                    opacityPercent = 100,
                    sizePercent = 10,
                    rotationDegrees = 0,
                ),
            ),
        ) { _, _, _ -> }.also(::keep)
        assertTrue(multiLineOutcome.failures.isEmpty())
        val exported = multiLineOutcome.outputs.single().file
        assertTrue(exported.isFile)
        assertTrue(exported.name.endsWith("_watermarked.png"))
        assertTrue(exported.name.toByteArray(Charsets.UTF_8).size <= 255)
        decode(exported).use { bitmap ->
            assertTrue(countPixels(bitmap) { Color.red(it) > 200 } > 50)
        }

        // Mid-batch cancellation removes already written outputs and the temporary run directory.
        val root = File(app.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Natsuko/${Feature.ADD_WATERMARK.folderName}")
        val beforeDirs = root.listFiles()?.map { it.name }.orEmpty().toSet()
        val second = png("second_cancel.png", 360, 240)
        var cancelled = false
        try {
            processor.process(
                listOf(input(sample), input(second)),
                WatermarkOptions(type = WatermarkType.VISIBLE, text = "Cancel test"),
            ) { completed, _, _ ->
                if (completed >= 1) throw java.util.concurrent.CancellationException("stop mid-batch")
            }
        } catch (_: java.util.concurrent.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        val afterDirs = root.listFiles()?.map { it.name }.orEmpty().toSet()
        assertEquals(beforeDirs, afterDirs)
    }

    @Test
    fun batchSelectionRemovalAndSettingsFollowTheConfigurationPage() = runBlocking {
        val first = png("first.png", 160, 120)
        val second = png("second.png", 120, 160)
        val third = png("third.png", 200, 100)
        val model = newViewModel()
        open(model, first, second, third)

        onMain { model.selectWatermarkPreview(2) }
        val onThird = awaitPreview(model)
        assertEquals(ImageSize(200, 100), onThird.watermarkPreviewSourceSize)
        val thirdPreview = checkNotNull(onThird.watermarkPreviewBitmap)

        // Removing an earlier image keeps the previewed one without decoding it again.
        onMain { model.removeWatermarkInput(0) }
        val shifted = model.state.value
        assertEquals(listOf("second.png", "third.png"), shifted.inputs.map { it.displayName })
        assertEquals(1, shifted.watermarkPreviewIndex)
        assertFalse(shifted.watermarkPreviewLoading)
        assertSame(thirdPreview, shifted.watermarkPreviewBitmap)

        // Removing the previewed image shows its neighbour.
        onMain { model.removeWatermarkInput(1) }
        val remaining = awaitPreview(model)
        assertEquals(listOf("second.png"), remaining.inputs.map { it.displayName })
        assertEquals(0, remaining.watermarkPreviewIndex)
        assertEquals(ImageSize(120, 160), remaining.watermarkPreviewSourceSize)

        onMain { model.removeWatermarkInput(0) }
        val empty = model.state.value
        assertTrue(empty.inputs.isEmpty())
        assertNull(empty.watermarkPreviewBitmap)
        assertFalse(empty.watermarkPreviewLoading)
        onMain {
            model.updateWatermarkText("Natsuko")
            model.process()
        }
        assertRejected(model, text(R.string.backend_select_file))

        // Leaving the default angle follows the layout; a chosen angle is kept.
        onMain { model.updateWatermarkPlacement(WatermarkPlacement.CENTER) }
        assertEquals(WatermarkOptions.DEFAULT_SINGLE_ROTATION, model.state.value.watermarkOptions.visible.rotationDegrees)
        onMain { model.updateWatermarkPlacement(WatermarkPlacement.TILED) }
        assertEquals(WatermarkOptions.DEFAULT_TILED_ROTATION, model.state.value.watermarkOptions.visible.rotationDegrees)
        onMain {
            model.updateWatermarkRotation(15)
            model.updateWatermarkPlacement(WatermarkPlacement.BOTTOM_RIGHT)
        }
        assertEquals(15, model.state.value.watermarkOptions.visible.rotationDegrees)
        onMain { model.updateWatermarkPlacement(WatermarkPlacement.TILED) }
        assertEquals(15, model.state.value.watermarkOptions.visible.rotationDegrees)

        // Every slider value is clamped to its range.
        onMain {
            model.updateWatermarkOpacity(0)
            model.updateWatermarkSize(99)
            model.updateWatermarkRotation(-200)
        }
        model.state.value.watermarkOptions.visible.let {
            assertEquals(WatermarkOptions.MIN_OPACITY, it.opacityPercent)
            assertEquals(WatermarkOptions.MAX_SIZE_PERCENT, it.sizePercent)
            assertEquals(WatermarkOptions.MIN_ROTATION, it.rotationDegrees)
        }

        // Choosing again keeps the text and settings; a new visit starts over.
        val kept = model.state.value.watermarkOptions
        val reopened = open(model, third)
        assertEquals(kept, reopened.watermarkOptions)
        assertEquals(listOf("third.png"), reopened.inputs.map { it.displayName })
        onMain { model.back() }
        assertEquals(AppScreen.HOME, model.state.value.screen)
        assertEquals(WatermarkOptions(), open(model, first).watermarkOptions)
    }

    @Test
    fun configurationScreenSwitchesModesAndImagesAndShowsAnInspectedWatermark() {
        val watermark = "Natsuko 隐水印 ✓"
        val marked = processor.process(
            listOf(input(texturedPng("marked.png", 320, 240, seed = 3))),
            WatermarkOptions(type = WatermarkType.INVISIBLE, text = watermark),
        ) { _, _, _ -> }.also(::keep).outputs.single().file
        val plain = png("plain.png", 320, 240)
        val third = png("third.png", 200, 300)
        val model = newViewModel()
        composeRule.setContent { NatsukoTheme { NatsukoApp(model) } }
        onMain { model.acceptSelection(Feature.ADD_WATERMARK, listOf(uri(plain), uri(marked), uri(third))) }
        composeRule.waitUntil(15_000) { model.state.value.let { it.screen == AppScreen.WATERMARK_CONFIGURE && !it.watermarkPreviewLoading } }
        val list = composeRule.onNodeWithTag("watermark-configure-list")

        composeRule.onNodeWithTag("watermark-preview-image").assertIsDisplayed()
        composeRule.onNodeWithTag("watermark-preview-name").assertTextEquals("plain.png")
        composeRule.onNodeWithTag("watermark-start-button").assertIsNotEnabled()

        // Typing a watermark enables Start.
        list.performScrollToNode(hasTestTag("watermark-text-input"))
        composeRule.onNodeWithTag("watermark-text-input").performTextInput("Natsuko")
        composeRule.waitUntil(5_000) { model.state.value.watermarkOptions.text == "Natsuko" }
        composeRule.onNodeWithTag("watermark-start-button").assertIsEnabled()

        list.performScrollToNode(hasTestTag("watermark-placement-CENTER"))
        composeRule.onNodeWithTag("watermark-placement-CENTER").performClick()
        composeRule.runOnIdle { assertEquals(WatermarkPlacement.CENTER, model.state.value.watermarkOptions.visible.placement) }

        // Invisible mode replaces the layout controls with the strength choice.
        list.performScrollToNode(hasTestTag("watermark-type-invisible"))
        composeRule.onNodeWithTag("watermark-type-invisible").performClick()
        composeRule.runOnIdle { assertEquals(WatermarkType.INVISIBLE, model.state.value.watermarkOptions.type) }
        composeRule.onNodeWithTag("watermark-invisible-badge").assertIsDisplayed()
        composeRule.onAllNodesWithTag("watermark-placement-CENTER").assertCountEquals(0)
        list.performScrollToNode(hasTestTag("watermark-strength-HIGH"))
        composeRule.onNodeWithTag("watermark-strength-HIGH").performClick()
        composeRule.runOnIdle { assertEquals(InvisibleWatermarkStrength.HIGH, model.state.value.watermarkOptions.invisible.strength) }

        // The batch strip changes the previewed and inspected image.
        list.performScrollToNode(hasTestTag("watermark-batch-strip"))
        // Tap the lower-left of the tile: its upper-right quadrant is the remove button.
        composeRule.onNodeWithTag("watermark-batch-item-1").performTouchInput { click(Offset(width * 0.25f, height * 0.75f)) }
        composeRule.waitUntil(15_000) { model.state.value.let { it.watermarkPreviewIndex == 1 && !it.watermarkPreviewLoading } }
        composeRule.onNodeWithTag("watermark-preview-name").assertTextEquals(marked.name)

        list.performScrollToNode(hasTestTag("watermark-inspect-button"))
        composeRule.onNodeWithTag("watermark-inspect-button").performClick()
        composeRule.waitUntil(15_000) { model.state.value.watermarkInspection is WatermarkInspectionState.Found }
        composeRule.onNodeWithTag("watermark-inspect-found-text").assertTextEquals(watermark)
        composeRule.onNodeWithTag("watermark-inspect-copy").assertIsDisplayed()
        composeRule.onNodeWithTag("watermark-inspect-close").performClick()
        composeRule.onAllNodesWithTag("watermark-inspect-dialog").assertCountEquals(0)
        composeRule.runOnIdle { assertEquals(WatermarkInspectionState.Idle, model.state.value.watermarkInspection) }

        // Removing the first image keeps the previewed one.
        list.performScrollToNode(hasTestTag("watermark-batch-strip"))
        composeRule.onNodeWithTag("watermark-batch-remove-0").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(marked.name, "third.png"), model.state.value.inputs.map { it.displayName })
            assertEquals(0, model.state.value.watermarkPreviewIndex)
        }
        composeRule.onNodeWithTag("watermark-preview-name").assertTextEquals(marked.name)

        // Visible mode returns with the chosen layout, and Start produces a reviewable result.
        list.performScrollToNode(hasTestTag("watermark-type-visible"))
        composeRule.onNodeWithTag("watermark-type-visible").performClick()
        list.performScrollToNode(hasTestTag("watermark-placement-CENTER"))
        composeRule.onNodeWithTag("watermark-placement-CENTER").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(WatermarkPlacement.CENTER, model.state.value.watermarkOptions.visible.placement) }
        composeRule.onNodeWithTag("watermark-start-button").performClick()
        composeRule.waitUntil(30_000) { model.state.value.screen == AppScreen.RESULT }
        composeRule.onNodeWithTag("watermark-result-gallery").assertExists()
        composeRule.runOnIdle {
            assertEquals(
                listOf("1_${marked.nameWithoutExtension}_watermarked.png", "2_third_watermarked.png"),
                model.state.value.outcome!!.outputs.map { it.file.name },
            )
        }
    }

    private suspend fun open(model: NatsukoViewModel, vararg files: File): NatsukoUiState {
        val uris = files.map(::uri)
        onMain { model.acceptSelection(Feature.ADD_WATERMARK, uris) }
        return awaitState(model) {
            it.screen == AppScreen.WATERMARK_CONFIGURE && it.inputs.map { input -> input.uri } == uris && !it.watermarkPreviewLoading
        }
    }

    private suspend fun awaitPreview(model: NatsukoViewModel): NatsukoUiState =
        awaitState(model) { it.screen == AppScreen.WATERMARK_CONFIGURE && !it.watermarkPreviewLoading }

    private suspend fun awaitResult(model: NatsukoViewModel): ProcessingOutcome {
        val result = awaitState(model, timeoutMillis = 60_000) { it.screen == AppScreen.RESULT && !it.isProcessing }
        return checkNotNull(result.outcome).also(::keep)
    }

    private fun assertRejected(model: NatsukoViewModel, message: UiText) {
        val state = model.state.value
        assertEquals(message, state.errorMessage)
        assertFalse(state.isProcessing)
        assertNull(state.outcome)
        assertEquals(AppScreen.WATERMARK_CONFIGURE, state.screen)
        onMain { model.dismissError() }
    }

    private suspend fun awaitState(
        model: NatsukoViewModel,
        timeoutMillis: Long = 15_000,
        predicate: (NatsukoUiState) -> Boolean,
    ): NatsukoUiState = withTimeout(timeoutMillis) { model.state.first(predicate) }

    private fun newViewModel(): NatsukoViewModel {
        lateinit var created: NatsukoViewModel
        onMain {
            created = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[
                "watermark-${UUID.randomUUID()}", NatsukoViewModel::class.java,
            ]
        }
        viewModels += created
        return created
    }

    private fun keep(outcome: ProcessingOutcome) {
        outputs += outcome.outputs.map { it.file }
    }

    private fun input(file: File) = InputItem(uri(file), file.name, null)

    private fun share(action: String) = Intent(action).setComponent(ComponentName(app, ALIAS)).setType("image/*")

    private fun png(name: String, width: Int, height: Int, colorAt: (Int, Int) -> Int = ::gradientColor): File =
        write(name, width, height, Bitmap.CompressFormat.PNG, 100, colorAt)

    private fun jpeg(name: String, width: Int, height: Int, colorAt: (Int, Int) -> Int = ::gradientColor): File =
        write(name, width, height, Bitmap.CompressFormat.JPEG, 95, colorAt)

    private fun texturedPng(name: String, width: Int, height: Int, seed: Int): File =
        write(name, width, height, Bitmap.CompressFormat.PNG, 100, texture(seed))

    private fun texturedJpeg(name: String, width: Int, height: Int, seed: Int): File =
        write(name, width, height, Bitmap.CompressFormat.JPEG, 95, texture(seed))

    private fun write(
        name: String,
        width: Int,
        height: Int,
        format: Bitmap.CompressFormat,
        quality: Int,
        colorAt: (Int, Int) -> Int,
    ): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val pixels = IntArray(width * height) { colorAt(it % width, it / width) }
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
            return File(fixtures, name).also { file ->
                file.outputStream().use { assertTrue(bitmap.compress(format, quality, it)) }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun gradientColor(x: Int, y: Int): Int = Color.rgb((x * 7) % 256, (y * 5) % 256, ((x + y) * 3) % 256)

    /** Photo-like content: smooth shading, mid-frequency structure, fine grain, and a few hard edges. */
    private fun texture(seed: Int): (Int, Int) -> Int {
        val random = Random(seed)
        return { x, y ->
            var value = 120.0 + 50.0 * sin(x / 23.0) * cos(y / 31.0) + 25.0 * sin((x + 2 * y) / 7.3) + random.nextInt(-12, 13)
            if ((x / 97 + y / 61) % 3 == 0) value += 60.0
            Color.rgb(channel(value + 20.0 * sin(y / 40.0)), channel(value), channel(value - 15.0 * cos(x / 50.0)))
        }
    }

    private fun channel(value: Double) = value.roundToInt().coerceIn(0, 255)

    /** Real Android JPEG encoding of [file], the way a messaging app would recompress it. */
    private fun reencodeJpeg(file: File, quality: Int): File = decode(file).use { bitmap ->
        File(fixtures, "${file.nameWithoutExtension}-q$quality.jpg").also { jpeg ->
            jpeg.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, it)) }
        }
    }

    private fun decode(file: File): Bitmap = checkNotNull(
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }),
    ) { "Unable to decode $file" }

    private inline fun <T> Bitmap.use(block: (Bitmap) -> T): T = try {
        block(this)
    } finally {
        recycle()
    }

    private fun Bitmap.pixels(): IntArray = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

    private fun countPixels(bitmap: Bitmap, predicate: (Int) -> Boolean): Int = bitmap.pixels().count(predicate)

    private fun changedBounds(bitmap: Bitmap, changed: (Int) -> Boolean): android.graphics.Rect? {
        val pixels = bitmap.pixels()
        var bounds: android.graphics.Rect? = null
        for (index in pixels.indices) {
            if (!changed(pixels[index])) continue
            val x = index % bitmap.width
            val y = index / bitmap.width
            bounds = bounds?.apply { union(x, y) } ?: android.graphics.Rect(x, y, x, y)
        }
        return bounds
    }

    private fun countDifferences(first: Bitmap, second: Bitmap, tolerance: Int): Int {
        val a = first.pixels()
        val b = second.pixels()
        return a.indices.count { index ->
            abs(Color.red(a[index]) - Color.red(b[index])) > tolerance ||
                abs(Color.green(a[index]) - Color.green(b[index])) > tolerance ||
                abs(Color.blue(a[index]) - Color.blue(b[index])) > tolerance
        }
    }

    private fun meanAbsoluteDifference(first: Bitmap, second: Bitmap): Double {
        val a = first.pixels()
        val b = second.pixels()
        var total = 0L
        for (index in a.indices) {
            total += abs(Color.red(a[index]) - Color.red(b[index])) +
                abs(Color.green(a[index]) - Color.green(b[index])) +
                abs(Color.blue(a[index]) - Color.blue(b[index]))
        }
        return total.toDouble() / (a.size * 3)
    }

    private fun assertPng(file: File) {
        DataInputStream(file.inputStream()).use { assertEquals(PNG_SIGNATURE, it.readLong()) }
    }

    private fun uri(file: File): Uri = FileProvider.getUriForFile(app, "${BuildConfig.APPLICATION_ID}.files", file)

    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)

    private companion object {
        const val ALIAS = "com.poppinzhang.natsuko.share.AddWatermarkShare"
        const val PNG_SIGNATURE = -8552249625308161526L
    }
}
