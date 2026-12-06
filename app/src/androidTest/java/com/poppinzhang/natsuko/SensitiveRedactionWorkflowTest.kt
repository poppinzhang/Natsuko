package com.poppinzhang.natsuko

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.data.OutputStoragePreferences
import com.poppinzhang.natsuko.data.ShareImportParser
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.processing.RedactionStyleRegistry
import com.poppinzhang.natsuko.processing.SensitiveRecognition
import com.poppinzhang.natsuko.processing.SensitiveRedactionProcessor
import com.poppinzhang.natsuko.processing.TextDetection
import com.poppinzhang.natsuko.processing.VisualDetection
import com.poppinzhang.natsuko.processing.recognizeSensitiveRegions
import com.poppinzhang.natsuko.ui.AppScreen
import com.poppinzhang.natsuko.ui.NatsukoViewModel
import com.poppinzhang.natsuko.ui.RedactionState
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveRedactionWorkflowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as Application
    private val store = ViewModelStore()
    private val preferences = OutputStoragePreferences(app)
    private val originalSettings = preferences.read()
    private val fixtures = File(app.filesDir, "redaction-test-${UUID.randomUUID()}")
    private val results = mutableListOf<File>()
    private val publicCopies = mutableListOf<Uri>()

    @Before
    fun setUp() {
        fixtures.mkdirs()
        preferences.setDirectory(null)
        preferences.setEnabled(false)
    }

    @After
    fun tearDown() {
        onMain { store.clear() }
        for (result in results) {
            result.delete()
            result.parentFile?.delete()
        }
        publicCopies.forEach { app.contentResolver.delete(it, null, null) }
        fixtures.deleteRecursively()
        preferences.setDirectory(originalSettings.treeUri, originalSettings.directoryLabel)
        preferences.setEnabled(originalSettings.enabled)
    }

    @Test
    fun bothShareActionsResolveAndMultipleImagesWaitForAnExplicitChoice() = runBlocking {
        val alias = "com.poppinzhang.natsuko.share.SensitiveRedactionShare"
        for (action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE)) {
            val share = Intent(action).setPackage(app.packageName).setType("image/png")
            assertTrue(app.packageManager.queryIntentActivities(share, PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.name == alias })
            assertEquals(Feature.SENSITIVE_REDACTION, ShareImportParser.feature(share.setComponent(ComponentName(app, alias))))
        }

        val first = image("first.png", 14, 9)
        val second = image("second.png", 9, 14)
        val calls = AtomicInteger()
        val model = model {
            calls.incrementAndGet()
            SensitiveRecognition(emptyList())
        }
        onMain {
            model.handleShareIntent(Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                component = ComponentName(app, alias)
                type = "image/png"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(uri(first), uri(second), uri(second)))
            })
        }
        val choices = withTimeout(10_000) { model.state.first { it.screen == AppScreen.REDACTION_CHOOSE }.inputs }
        assertEquals(listOf(uri(first), uri(second)), choices.map { it.uri })
        assertEquals(0, calls.get())
        onMain { model.chooseRedactionImage(choices.last()) }
        val review = review(model)
        assertEquals(9, review.bitmap.width)
        assertEquals(1, calls.get())
        assertEquals(text(R.string.redaction_no_detections), review.notice)
        onMain { model.exportRedaction(review) }
        assertNull(model.state.value.outcome)
        assertFalse(model.state.value.isProcessing)
        onMain { model.back() }
        assertEquals(AppScreen.HOME, model.state.value.screen)

        onMain {
            model.handleShareIntent(Intent(Intent.ACTION_SEND).apply {
                component = ComponentName(app, alias)
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri(first))
            })
        }
        assertEquals(14, review(model).bitmap.width)
    }

    @Test
    fun sharedUnlabeledNameIsSuggestedAndRedactedInTheExport() = runBlocking {
        val screenshot = File(fixtures, "message.png")
        val original = Bitmap.createBitmap(960, 320, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(original)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 52f }
            val prefix = "请把包裹交给"
            val name = "陈雨宁"
            val left = 48f
            val baseline = 110
            canvas.drawText(prefix + name + "。", left, baseline.toFloat(), paint)
            canvas.drawText("打开设置，查看详情。", left, 238f, paint)
            val nameInk = Rect().also {
                paint.getTextBounds(name, 0, name.length, it)
                it.offset((left + paint.measureText(prefix)).toInt(), baseline)
            }
            screenshot.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.PNG, 100, it)) }

            lateinit var model: NatsukoViewModel
            onMain {
                val factory = ViewModelProvider.AndroidViewModelFactory.getInstance(app)
                model = ViewModelProvider(store, factory)[NatsukoViewModel::class.java]
                model.handleShareIntent(Intent(Intent.ACTION_SEND).apply {
                    component = ComponentName(app, "com.poppinzhang.natsuko.share.SensitiveRedactionShare")
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri(screenshot))
                })
            }
            val review = review(model)
            assertNull(review.notice)
            assertTrue("No suggested box covers the name", review.regions.any { it.contains(nameInk) })
            onMain { model.exportRedaction(review) }
            val exported = BitmapFactory.decodeFile(output(model).absolutePath)
            try {
                for (y in nameInk.top until nameInk.bottom) {
                    for (x in nameInk.left until nameInk.right) assertEquals(Color.BLACK, exported.getPixel(x, y))
                }
                val row = IntArray(original.width)
                val exportedRow = IntArray(original.width)
                for (y in 160 until original.height) {
                    original.getPixels(row, 0, row.size, 0, y, row.size, 1)
                    exported.getPixels(exportedRow, 0, row.size, 0, y, row.size, 1)
                    assertArrayEquals("The ordinary settings line changed", row, exportedRow)
                }
            } finally {
                exported.recycle()
            }
        } finally {
            original.recycle()
        }
    }

    @Test
    fun oneFailedStageKeepsOtherSuggestionsAndBothFailuresAllowManualReview() = runBlocking {
        val file = image("private.png", 8, 8)
        val model = model { bitmap ->
            recognizeSensitiveRegions(bitmap, detectText = { throw IOException() }, detectVisuals = {
                VisualDetection(listOf(Rect(-1, 2, 4, 6), Rect(30, 30, 35, 35)))
            })
        }
        open(model, file)
        val partial = review(model)
        assertEquals(listOf(Rect(0, 2, 4, 6)), partial.regions)
        assertEquals(text(R.string.redaction_text_failed), partial.notice)
        onMain { model.removeRedactionRegion(partial, 0) }
        val empty = review(model)
        onMain {
            model.addRedactionRegion(empty, Rect(-2, -2, -1, -1))
            model.exportRedaction(empty)
        }
        assertFalse(model.state.value.isProcessing)
        assertNull(model.state.value.outcome)

        val failed = model { bitmap ->
            recognizeSensitiveRegions(bitmap, detectText = { throw IOException() }, detectVisuals = { throw IOException() })
        }
        open(failed, file)
        val manual = review(failed)
        assertEquals(text(R.string.redaction_recognition_failed), manual.notice)
        onMain { failed.addRedactionRegion(manual, Rect(1, 1, 4, 4)) }
        val marked = review(failed)
        onMain { failed.exportRedaction(marked) }
        val result = output(failed)
        val pixels = BitmapFactory.decodeFile(result.absolutePath)
        assertEquals(Color.BLACK, pixels.getPixel(1, 1))
        assertEquals(255, Color.alpha(pixels.getPixel(3, 3)))
        assertEquals(Color.TRANSPARENT, pixels.getPixel(0, 0))
        pixels.recycle()
    }

    @Test
    fun exportUsesReviewedOrientedPixelsAfterSourceChangesAndDropsPrivateMetadata() = runBlocking {
        val source = image("confidential-record.jpg", 12, 7)
        val tag = "PRIVATE-SOURCE-DESCRIPTION"
        ExifInterface(source).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, tag)
            saveAttributes()
        }
        assertEquals(tag, ExifInterface(source).getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
        val model = model { bitmap ->
            recognizeSensitiveRegions(bitmap, detectText = { TextDetection(listOf(Rect(-2, 2, 4, 8))) }, detectVisuals = { VisualDetection(emptyList()) })
        }
        open(model, source)
        val reviewed = review(model)
        assertEquals(7 to 12, reviewed.bitmap.width to reviewed.bitmap.height)
        val before = IntArray(7 * 12).also { reviewed.bitmap.getPixels(it, 0, 7, 0, 0, 7, 12) }
        val replacement = image("replacement.jpg", 12, 7, Color.YELLOW).readBytes()
        source.writeBytes(replacement)
        onMain { model.addRedactionRegion(reviewed, Rect(5, 5, 40, 40)) }
        val updated = review(model)
        onMain { model.exportRedaction(reviewed) } // An export action from an older composition.
        assertFalse(model.state.value.isProcessing)
        onMain { model.exportRedaction(updated) }
        val file = output(model)
        assertTrue(file.name.startsWith("redacted-"))
        assertFalse(file.name.contains("confidential"))
        assertArrayEquals(replacement, source.readBytes())
        val chunks = pngChunks(file)
        assertTrue(chunks.contains("IDAT"))
        assertTrue(chunks.intersect(setOf("eXIf", "tEXt", "zTXt", "iTXt", "acTL")).isEmpty())
        assertFalse(file.readBytes().toString(Charsets.ISO_8859_1).contains(tag))
        val decoded = BitmapFactory.decodeFile(file.absolutePath)
        assertEquals(7 to 12, decoded.width to decoded.height)
        for (y in 0 until 12) {
            for (x in 0 until 7) {
                val expected = if (updated.regions.any { it.contains(x, y) }) Color.BLACK else before[y * 7 + x]
                assertEquals("pixel ($x,$y)", expected, decoded.getPixel(x, y))
            }
        }
        decoded.recycle()
        assertNull(model.state.value.redaction)
        val artifact = model.state.value.outcome!!.outputs.single()
        assertEquals("image/png", artifact.mimeType)
        val shared = OutputRepository(app).shareUri(artifact)
        assertEquals("content", shared.scheme)
        assertArrayEquals(file.readBytes(), app.contentResolver.openInputStream(shared)!!.use { it.readBytes() })
    }

    @Test
    fun lateRecognitionCannotRestoreAnOldReviewAfterAReplacementOrBack() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val model = model {
            if (calls.incrementAndGet() == 1) {
                started.complete(Unit)
                withContext(NonCancellable) { release.await() }
            }
            SensitiveRecognition(listOf(Rect(0, 0, it.width, 2)))
        }
        val first = image("old.png", 10, 10)
        val second = image("new.png", 20, 20)
        try {
            open(model, first)
            withTimeout(10_000) { started.await() }
            open(model, second)
        } finally {
            release.complete(Unit)
        }
        val current = review(model)
        assertEquals(20, current.bitmap.width)
        assertEquals(listOf(Rect(0, 0, 20, 2)), current.regions)
        onMain {
            model.back()
            model.exportRedaction(current)
        }
        assertEquals(AppScreen.HOME, model.state.value.screen)
        assertNull(model.state.value.outcome)
    }

    @Test
    fun selectedBlueExportsExactPixelsAndDropsSourceMetadata() = runBlocking {
        val file = image("private-blue.jpg", 64, 48)
        val tag = "PRIVATE-BLUE-DESCRIPTION"
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, tag)
            saveAttributes()
        }
        assertEquals(tag, ExifInterface(file).getAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION))
        val mask = Rect(4, 6, 41, 36)
        val result = exportWithStyle(file, mask, "solid_blue") { output ->
            for (y in mask.top until mask.bottom) for (x in mask.left until mask.right) {
                assertEquals(0xFF1E88E5.toInt(), output.getPixel(x, y))
            }
        }
        assertTrue(pngChunks(result).intersect(setOf("eXIf", "tEXt", "iTXt", "zTXt")).isEmpty())
        assertFalse(result.readBytes().toString(Charsets.ISO_8859_1).contains(tag))
    }

    @Test
    fun selectedFiltersSmoothOrBlockOnlyTheReviewedPattern() = runBlocking {
        val mask = Rect(10, 8, 130, 68)
        val edge = mask.left + 55 // Halfway through a ten-pixel mosaic block.
        val source = patternedPng { x, y ->
            when {
                mask.contains(x, y) -> if (x < edge) Color.BLACK else Color.WHITE
                (x + y) % 2 == 0 -> Color.TRANSPARENT
                else -> 0x80FF00FF.toInt()
            }
        }
        for (id in listOf("blur_medium", "blur_mosaic")) {
            exportWithStyle(source, mask, id) { output ->
                val y = mask.centerY()
                assertEquals(Color.BLACK, output.getPixel(mask.left, y))
                assertEquals(Color.WHITE, output.getPixel(mask.right - 1, y))
                if (id == "blur_mosaic") {
                    for (x in edge - 5 until edge + 5) assertEquals(Color.rgb(128, 128, 128), output.getPixel(x, y))
                    assertEquals(Color.BLACK, output.getPixel(edge - 6, y))
                    assertEquals(Color.WHITE, output.getPixel(edge + 5, y))
                } else {
                    var previous = 0
                    for (x in edge - 5 until edge + 5) {
                        val color = output.getPixel(x, y)
                        val level = Color.red(color)
                        assertTrue("Smooth transition at ($x,$y)", level in (previous + 1)..254)
                        assertEquals(Color.rgb(level, level, level), color)
                        previous = level
                    }
                }
            }
        }
    }

    @Test
    fun cuteExportsCoverEverySourcePixelIncludingTransparentCorners() = runBlocking {
        val mask = Rect(10, 8, 120, 68)
        val source = patternedPng { x, y ->
            if ((x + y) % 2 == 0) Color.TRANSPARENT else Color.MAGENTA
        }
        for ((id, background) in listOf(
            "cute_blue_dots" to 0xFF9FDED6.toInt(), "cute_pink_dots" to 0xFFF6B8C8.toInt(),
            "cute_cream_hearts" to 0xFFFFF6E8.toInt(), "cute_cream_bandaid" to 0xFFFBF0CC.toInt(),
            "cute_marker_scribble" to 0xFFF6F1E6.toInt(),
            "cute_pencil_scribble" to 0xFFF2ECE0.toInt(),
        )) {
            exportWithStyle(source, mask, id) { output ->
                val palette = mutableSetOf<Int>()
                for (y in mask.top until mask.bottom) for (x in mask.left until mask.right) {
                    val color = output.getPixel(x, y)
                    assertEquals("Uncovered pixel in $id at ($x,$y)", 255, Color.alpha(color))
                    assertTrue(color != Color.MAGENTA)
                    palette += color
                }
                assertTrue("$id should draw its background and artwork", background in palette && palette.size > 1)
                if (id == "cute_pencil_scribble") assertGraphitePalette(palette)
                if (id == "cute_marker_scribble") {
                    assertTrue("Export should preserve the marker texture", palette.size >= 8)
                    assertTrue("Export should preserve dark ink at the turns",
                        palette.any { Color.red(it) < 55 && Color.green(it) < 58 && Color.blue(it) < 68 })
                }
                if (id == "cute_cream_bandaid") {
                    for (y in listOf(mask.top, mask.bottom - 1)) for (x in listOf(mask.left, mask.right - 1)) {
                        assertEquals("Band-aid corner at ($x,$y)", background, output.getPixel(x, y))
                    }
                }
            }
        }
    }

    @Test
    fun pencilSwatchAndMaskAreRepeatableWhileDrawingConcurrentlyOverDifferentSources() = runBlocking {
        val pencil = checkNotNull(RedactionStyleRegistry.findById("cute_pencil_scribble"))
        fun render(swatch: Boolean, background: Int): IntArray {
            val w = if (swatch) 62 else 256
            val h = if (swatch) 48 else 100
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(background)
                if (swatch) pencil.renderSwatch(Canvas(bitmap), w.toFloat(), h.toFloat())
                else {
                    val rect = Rect(0, 0, w, h)
                    pencil.renderMask(Canvas(bitmap), RectF(rect), bitmap, rect)
                }
                return IntArray(w * h).also { bitmap.getPixels(it, 0, w, 0, 0, w, h) }
            } finally {
                bitmap.recycle()
            }
        }
        val start = CyclicBarrier(2)
        val expected = listOf(true, false).associateWith { swatch ->
            render(swatch, Color.TRANSPARENT).also {
                assertTrue(it.all { pixel -> Color.alpha(pixel) == 255 })
                assertTrue(0xFFF2ECE0.toInt() in it)
                assertGraphitePalette(it.toSet())
            }
        }
        expected.map { (swatch, pixels) ->
            async(Dispatchers.IO) {
                start.await(10, TimeUnit.SECONDS)
                repeat(12) { assertArrayEquals(pixels, render(swatch, Color.MAGENTA)) }
            }
        }.awaitAll()
        Unit
    }

    @Test
    fun animatedCorruptAndOversizedInputHaveLocalizedErrorsBeforeDetection() = runBlocking {
        val model = model { error("Detector should not run for invalid media") }
        val gif = File(fixtures, "animated.gif").apply {
            writeBytes(instrumentation.context.assets.open("video/sample.gif").use { it.readBytes() })
        }
        val apng = File(fixtures, "animated.png").apply {
            writeBytes(instrumentation.context.assets.open("redaction/two-frame.png").use { it.readBytes() })
        }
        val corrupt = File(fixtures, "broken.png").apply { writeText("broken") }
        for ((file, errorId) in listOf(
            gif to R.string.redaction_animated,
            apng to R.string.redaction_animated,
            corrupt to R.string.backend_image_invalid,
            image("oversized.png", 8193, 1) to R.string.redaction_pixel_limit,
        )) {
            open(model, file)
            val state = withTimeout(10_000) { model.state.first { it.redaction is RedactionState.Failed } }
            assertEquals(text(errorId), (state.redaction as RedactionState.Failed).message)
            assertNull(state.outcome)
            onMain { model.back() }
        }
    }

    @Test
    fun savingToDownloadsPublishesOnlyTheReviewedPngInTheFeatureFolder() = runBlocking {
        preferences.setEnabled(true)
        val source = image("private-record.png", 12, 12)
        val original = source.readBytes()
        val model = model { SensitiveRecognition(listOf(Rect(0, 0, 4, 4))) }
        open(model, source)
        val reviewed = review(model)
        assertNull(model.state.value.outcome)
        onMain { model.exportRedaction(reviewed) }
        output(model)
        val artifact = withTimeout(10_000) {
            model.state.first { it.outcome?.outputs?.singleOrNull()?.userStorage != null || it.storageFailures.isNotEmpty() }
        }.outcome!!.outputs.single()
        val saved = checkNotNull(artifact.userStorage)
        publicCopies += saved.uri
        assertEquals("Download/Natsuko/SensitiveRedaction", saved.directoryLabel)
        assertArrayEquals(original, source.readBytes())
        assertArrayEquals(artifact.file.readBytes(), app.contentResolver.openInputStream(saved.uri)!!.use { it.readBytes() })
        assertEquals(saved.uri, OutputRepository(app).shareUri(artifact))
    }

    @Test
    fun cancelledWriterDiscardsItsPartialPng() {
        val processor = SensitiveRedactionProcessor(app, OutputRepository(app))
        val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val runs = File(app.getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES), "Natsuko/SensitiveRedaction")
        val previous = runs.listFiles().orEmpty().toSet()
        var checkpointAfterOpen = false
        try {
            processor.export(bitmap, listOf(Rect(0, 0, 2, 2))) {
                if (runs.listFiles().orEmpty().any { it !in previous && it.listFiles().orEmpty().isNotEmpty() }) {
                    checkpointAfterOpen = true
                    throw CancellationException()
                }
            }
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) {
            assertTrue(checkpointAfterOpen)
            assertEquals(previous, runs.listFiles().orEmpty().toSet())
        } finally {
            bitmap.recycle()
        }
    }

    private fun open(model: NatsukoViewModel, file: File) = onMain {
        model.acceptSelection(Feature.SENSITIVE_REDACTION, listOf(uri(file)))
    }

    private fun patternedPng(colorAt: (Int, Int) -> Int): File {
        val bitmap = Bitmap.createBitmap(140, 80, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) bitmap.setPixel(x, y, colorAt(x, y))
            return File(fixtures, "pattern.png").also { file ->
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun exportWithStyle(source: File, mask: Rect, id: String, checkMask: (Bitmap) -> Unit): File {
        val model = model { SensitiveRecognition(listOf(mask)) }
        open(model, source)
        val review = review(model)
        val width = review.bitmap.width
        val height = review.bitmap.height
        val before = IntArray(width * height).also { review.bitmap.getPixels(it, 0, width, 0, 0, width, height) }
        onMain { model.updateRedactionStyle(review, checkNotNull(RedactionStyleRegistry.findById(id))) }
        val updated = review(model)
        assertEquals(id, updated.style.id)
        onMain { model.exportRedaction(updated) }
        val file = output(model)
        val output = BitmapFactory.decodeFile(file.absolutePath)
        try {
            assertEquals(width to height, output.width to output.height)
            for (y in 0 until height) for (x in 0 until width) {
                if (!mask.contains(x, y)) assertEquals("$id changed ($x,$y)", before[y * width + x], output.getPixel(x, y))
            }
            checkMask(output)
        } finally {
            output.recycle()
        }
        return file
    }

    private suspend fun review(model: NatsukoViewModel): RedactionState.Review = withTimeout(10_000) {
        model.state.first { it.redaction is RedactionState.Review }.redaction as RedactionState.Review
    }

    private suspend fun output(model: NatsukoViewModel): File = withTimeout(10_000) {
        model.state.first { it.screen == AppScreen.RESULT }.outcome!!.outputs.single().file.also(results::add)
    }

    private fun image(name: String, width: Int, height: Int, color: Int = Color.CYAN): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        if (height > 1) {
            bitmap.setPixel(0, 0, Color.TRANSPARENT)
            bitmap.setPixel(1, 1, Color.TRANSPARENT)
            bitmap.setPixel(width - 1, height - 1, Color.MAGENTA)
        }
        return File(fixtures, name).also { file ->
            val format = if (name.endsWith(".jpg")) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG
            file.outputStream().use { assertTrue(bitmap.compress(format, 96, it)) }
            bitmap.recycle()
        }
    }

    private fun pngChunks(file: File): List<String> = DataInputStream(file.inputStream().buffered()).use { input ->
        assertEquals(-8552249625308161526L, input.readLong())
        buildList {
            do {
                val length = input.readInt()
                val type = ByteArray(4).also(input::readFully).toString(Charsets.US_ASCII)
                add(type)
                assertEquals(length + 4, input.skipBytes(length + 4))
            } while (type != "IEND")
        }
    }

    private fun model(recognize: suspend (Bitmap) -> SensitiveRecognition): NatsukoViewModel {
        lateinit var model: NatsukoViewModel
        onMain {
            val factory = object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    NatsukoViewModel(app, detectSensitiveRegions = recognize) as T
            }
            model = ViewModelProvider(store, factory)[UUID.randomUUID().toString(), NatsukoViewModel::class.java]
        }
        return model
    }

    private fun uri(file: File): Uri = FileProvider.getUriForFile(app, "${BuildConfig.APPLICATION_ID}.files", file)
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
}

internal fun assertGraphitePalette(palette: Set<Int>) {
    assertTrue("The pencil grain should vary in tone", palette.size > 8)
    assertTrue("The heavy pencil strokes should contain dark neutral graphite", palette.any { pixel ->
        val r = Color.red(pixel)
        val g = Color.green(pixel)
        val b = Color.blue(pixel)
        maxOf(r, g, b) < 95 && maxOf(r, g, b) - minOf(r, g, b) <= 20
    })
}
