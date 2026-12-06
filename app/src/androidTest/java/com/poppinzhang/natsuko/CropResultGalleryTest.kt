package com.poppinzhang.natsuko

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.ThemeMode
import com.poppinzhang.natsuko.ui.CropResultGallery
import com.poppinzhang.natsuko.ui.decodeCropOutputBitmap
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CropResultGalleryTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val fixtureDir = File(context.filesDir, "crop-gallery-test-${UUID.randomUUID()}").apply { mkdirs() }

    @After
    fun cleanUp() {
        fixtureDir.deleteRecursively()
    }

    @Test
    fun emptyOutputsRendersNothing() {
        composeRule.setContent { NatsukoTheme { CropResultGallery(emptyList()) } }
        composeRule.onNodeWithTag("crop-result-gallery").assertDoesNotExist()
    }

    @Test
    fun singleOutputFitsFullCompositionProportionallyWithoutDecorativeCopy() {
        val file = createFourEdgeImage("single.png", width = 240, height = 120)
        val output = OutputArtifact(file, "image/png", "single.png", detail = "Black borders removed")

        composeRule.setContent {
            NatsukoTheme {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
                    item { CropResultGallery(listOf(output)) }
                }
            }
        }

        waitForImageNode(0)
        composeRule.onNodeWithTag("crop-result-gallery-single").assertIsDisplayed()
        composeRule.onNode(hasText("single.png", substring = true)).assertDoesNotExist()
        composeRule.onNode(hasText("Black borders removed", substring = true)).assertDoesNotExist()

        val imageBounds = bounds("crop-result-gallery-image-0")
        assertEquals(2.0f, imageBounds.width / imageBounds.height, 0.1f)
        val captured = composeRule.onNodeWithTag("crop-result-gallery-image-0", useUnmergedTree = true).captureToImage()
        assertPixelColor(captured, 0.5f, 0.14f, TOP_COLOR)
        assertPixelColor(captured, 0.5f, 0.86f, BOTTOM_COLOR)
        assertPixelColor(captured, 0.14f, 0.5f, LEFT_COLOR)
        assertPixelColor(captured, 0.86f, 0.5f, RIGHT_COLOR)
    }

    @Test
    fun threeOutputsFillSingleRowAndRenderActualBitmaps() {
        val colors = listOf(0xFFD94A4A.toInt(), 0xFF3E8E5A.toInt(), 0xFF3B6FD8.toInt())
        val outputs = colors.mapIndexed { index, color ->
            OutputArtifact(createSolidImage("three-$index.png", 120, 90, color), "image/png", "three-$index.png")
        }

        composeRule.setContent {
            NatsukoTheme {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
                    item { CropResultGallery(outputs) }
                }
            }
        }

        outputs.indices.forEach(::waitForImageNode)
        val tile0 = bounds("crop-result-gallery-tile-0")
        val tile2 = bounds("crop-result-gallery-tile-2")
        assertEquals(tile0.top, tile2.top, 2f)
        assertTrue(tile2.left > tile0.right)
        colors.forEachIndexed { index, color ->
            assertPixelColor(
                composeRule.onNodeWithTag("crop-result-gallery-image-$index", useUnmergedTree = true).captureToImage(),
                0.5f,
                0.5f,
                color,
            )
        }
    }

    @Test
    fun hundredOutputsDisplayTogetherInCompactMosaicWithSampledDecoding() {
        val largeFile = createSolidImage("large.png", 1600, 1200, 0xFF4A78B8.toInt())
        val sampled = decodeCropOutputBitmap(largeFile, maxWidthPx = 128, maxHeightPx = 128, lowRam = true)
        assertNotNull(sampled)
        try {
            assertTrue(sampled!!.width <= 128 && sampled.height <= 128)
        } finally {
            sampled?.recycle()
        }

        val firstColor = 0xFF228866.toInt()
        val lastColor = 0xFFCC4488.toInt()
        val firstFile = createSolidImage("b0.png", 80, 80, firstColor)
        val midFile = createSolidImage("bmid.png", 80, 80, 0xFF667799.toInt())
        val lastFile = createSolidImage("b99.png", 80, 80, lastColor)
        val outputs = List(100) { index ->
            val file = when (index) {
                0 -> firstFile
                99 -> lastFile
                else -> midFile
            }
            OutputArtifact(file, "image/png", "batch-$index.png")
        }

        composeRule.setContent {
            NatsukoTheme {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp)) {
                    item { CropResultGallery(outputs) }
                }
            }
        }

        waitForImageNode(0)
        waitForImageNode(99)
        composeRule.onNodeWithTag("crop-result-gallery-tile-0").assertIsDisplayed()
        composeRule.onNodeWithTag("crop-result-gallery-tile-99").assertIsDisplayed()
        val first = bounds("crop-result-gallery-tile-0")
        val last = bounds("crop-result-gallery-tile-99")
        assertTrue(last.left > first.right)
        assertTrue(last.top > first.bottom)
        assertPixelColor(
            composeRule.onNodeWithTag("crop-result-gallery-image-99", useUnmergedTree = true).captureToImage(),
            0.5f,
            0.5f,
            lastColor,
        )
    }

    @Test
    fun corruptedAndMissingFilesFallbackWithoutBlockingValidImages() {
        val valid = createSolidImage("valid.png", 100, 80, 0xFF33AA55.toInt())
        val corrupt = File(fixtureDir, "corrupt.png").apply { writeText("broken") }
        val missing = File(fixtureDir, "missing.png")
        assertNull(decodeCropOutputBitmap(corrupt, 128, 128, lowRam = true))
        assertNull(decodeCropOutputBitmap(missing, 128, 128, lowRam = true))

        composeRule.setContent {
            NatsukoTheme {
                CropResultGallery(
                    listOf(
                        OutputArtifact(valid, "image/png", "valid.png"),
                        OutputArtifact(corrupt, "image/png", "corrupt.png"),
                        OutputArtifact(missing, "image/png", "missing.png"),
                    ),
                )
            }
        }

        waitForImageNode(0)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeRule.onNodeWithTag("crop-result-gallery-unavailable-1", useUnmergedTree = true).assertIsDisplayed()
                composeRule.onNodeWithTag("crop-result-gallery-unavailable-2", useUnmergedTree = true).assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun lightDarkThemeAndRotationKeepGalleryValid() {
        val baseConfig = context.resources.configuration
        val configuration = mutableStateOf(configFor(baseConfig, dark = false, widthDp = 412, heightDp = 915))
        val themeMode = mutableStateOf(ThemeMode.LIGHT)
        val width = mutableStateOf(372.dp)
        val outputs = List(4) { i ->
            OutputArtifact(createSolidImage("rot-$i.png", 100, 80, 0xFF4466AA.toInt() + i * 0x1010), "image/png", "rot-$i.png")
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration.value) {
                NatsukoTheme(themeMode = themeMode.value) {
                    Box(Modifier.width(width.value)) { CropResultGallery(outputs) }
                }
            }
        }

        outputs.indices.forEach(::waitForImageNode)
        composeRule.runOnIdle {
            themeMode.value = ThemeMode.DARK
            configuration.value = configFor(baseConfig, dark = true, widthDp = 875, heightDp = 412)
            width.value = 600.dp
        }
        outputs.indices.forEach(::waitForImageNode)
        composeRule.onNodeWithTag("crop-result-gallery").assertIsDisplayed()
    }

    private fun waitForImageNode(index: Int) {
        composeRule.waitUntil(timeoutMillis = 15_000) {
            runCatching {
                val rect = bounds("crop-result-gallery-image-$index")
                rect.width > 0f && rect.height > 0f
            }.getOrDefault(false)
        }
        composeRule.waitForIdle()
    }

    private fun bounds(tag: String) = composeRule
        .onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode()
        .boundsInRoot

    private fun configFor(base: Configuration, dark: Boolean, widthDp: Int, heightDp: Int) =
        Configuration(base).apply {
            screenWidthDp = widthDp
            screenHeightDp = heightDp
            orientation = if (widthDp > heightDp) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }

    private fun createSolidImage(name: String, width: Int, height: Int, color: Int): File {
        val file = File(fixtureDir, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            FileOutputStream(file).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun createFourEdgeImage(name: String, width: Int, height: Int): File {
        val file = File(fixtureDir, name)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            val paint = Paint()
            canvas.drawColor(0xFF667788.toInt())
            paint.color = TOP_COLOR
            canvas.drawRect(0f, 0f, width.toFloat(), height / 4f, paint)
            paint.color = BOTTOM_COLOR
            canvas.drawRect(0f, height * 0.75f, width.toFloat(), height.toFloat(), paint)
            paint.color = LEFT_COLOR
            canvas.drawRect(0f, 0f, width / 4f, height.toFloat(), paint)
            paint.color = RIGHT_COLOR
            canvas.drawRect(width * 0.75f, 0f, width.toFloat(), height.toFloat(), paint)
            FileOutputStream(file).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        return file
    }

    private fun assertPixelColor(image: ImageBitmap, xFraction: Float, yFraction: Float, expected: Int) {
        val pixels = image.toPixelMap()
        val x = (pixels.width * xFraction).toInt().coerceIn(0, pixels.width - 1)
        val y = (pixels.height * yFraction).toInt().coerceIn(0, pixels.height - 1)
        val actual = pixels[x, y].toArgb()
        listOf(0, 8, 16, 24).forEach { shift ->
            assertEquals(
                "Color channel at ($x, $y)",
                (expected ushr shift and 0xFF).toFloat(),
                (actual ushr shift and 0xFF).toFloat(),
                8f,
            )
        }
    }

    private companion object {
        const val TOP_COLOR = 0xFFEE2222.toInt()
        const val BOTTOM_COLOR = 0xFF2244EE.toInt()
        const val LEFT_COLOR = 0xFF22CC44.toInt()
        const val RIGHT_COLOR = 0xFFFFDD22.toInt()
    }
}
