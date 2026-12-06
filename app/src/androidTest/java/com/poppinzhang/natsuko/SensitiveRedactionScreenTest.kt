package com.poppinzhang.natsuko

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.poppinzhang.natsuko.model.RedactionCategory
import com.poppinzhang.natsuko.model.ThemeMode
import com.poppinzhang.natsuko.processing.RedactionStyleRegistry
import com.poppinzhang.natsuko.processing.RedactionStyleRenderer
import com.poppinzhang.natsuko.ui.RedactionCanvasMargin
import com.poppinzhang.natsuko.ui.RedactionViewport
import com.poppinzhang.natsuko.ui.SensitiveRedactionScreen
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveRedactionScreenTest {
    private val durationScale = object : MotionDurationScale {
        override var scaleFactor = 1f
    }

    @get:Rule
    val composeRule = createComposeRule(effectContext = durationScale)

    private val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    private val first = Rect(20, 10, 80, 30)
    private val second = Rect(100, 50, 180, 90)
    private val previewArea = Rect(40, 20, 160, 80)
    private lateinit var context: Context

    /** Stands in for the caller: owns the region list and records what the screen asks for. */
    private class Review(initial: List<Rect>) {
        var regions by mutableStateOf(initial)
        var style by mutableStateOf(RedactionStyleRegistry.defaultStyle)
        var rejectEdits = false
        val added = mutableListOf<Rect>()
        val removed = mutableListOf<Int>()
        var exports = 0
    }

    @Test
    fun suggestedAreasAreListedWithTheMissWarningAndCanBeSaved() {
        val review = Review(listOf(first, second))
        show(review)
        composeRule.onNodeWithText(string(R.string.redaction_review_notice)).assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(areaCount(2))
        composeRule.onNodeWithTag("redaction-mask-0").assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-mask-1").assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-save").assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, review.exports)
            assertTrue(review.added.isEmpty() && review.removed.isEmpty())
        }
    }

    @Test
    fun nothingSuggestedRequiresMarkingAnAreaBeforeSaving() {
        val review = Review(emptyList())
        show(review)
        composeRule.onNodeWithText(string(R.string.redaction_review_notice)).assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_required))
        composeRule.onNodeWithTag("redaction-save").assertIsNotEnabled().performClick()
        composeRule.runOnIdle { assertEquals(0, review.exports) }

        // Half-pixel endpoints keep the outward rounding away from a pixel boundary.
        drag(imagePoint(40.5f, 20.5f), imagePoint(119.5f, 59.5f))

        composeRule.runOnIdle { assertEquals(listOf(Rect(40, 20, 120, 60)), review.added) }
        // The new area is selected, so a wrong drag can be removed straight away.
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_position, 1, 1))
        composeRule.onNodeWithTag("redaction-remove").assertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.redaction_review_notice)).assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-save").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, review.exports) }
    }

    @Test
    fun tappingAnAreaSelectsItForRemovalAndRemovalCanBeUndone() {
        val review = Review(listOf(first, second))
        show(review)
        composeRule.onNodeWithTag("redaction-mask-1").performClick()
        composeRule.onNodeWithTag("redaction-mask-1").assertIsSelected()
        composeRule.onNodeWithTag("redaction-mask-0").assertIsNotSelected()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_position, 2, 2))

        composeRule.onNodeWithTag("redaction-remove").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(1), review.removed)
            assertEquals(listOf(first), review.regions)
        }
        composeRule.onNodeWithTag("redaction-mask-1").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(areaCount(1))

        composeRule.onNodeWithTag("redaction-undo").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(second), review.added)
            assertEquals(listOf(first, second), review.regions)
        }
        composeRule.onNodeWithTag("redaction-undo").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-mask-1").assertIsSelected()
    }

    @Test
    fun removingTheLastAreaDisablesSavingAgain() {
        val review = Review(listOf(first))
        show(review)
        composeRule.onNodeWithTag("redaction-mask-0").performClick()
        composeRule.onNodeWithTag("redaction-remove").performClick()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_required))
        composeRule.onNodeWithTag("redaction-save").assertIsNotEnabled()
        composeRule.onNodeWithTag("redaction-undo").assertIsDisplayed()
    }

    @Test
    fun tapOutsideClearsTheSelectionAndAccidentalDragsAddNothing() {
        val review = Review(listOf(first))
        show(review)
        val onArea = imagePoint(50f, 20f)
        val away = imagePoint(150f, 75f)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput { click(onArea) }
        composeRule.onNodeWithTag("redaction-remove").assertIsDisplayed()

        // Separate taps: two quick taps close together are a double tap.
        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput { click(away) }
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(areaCount(1))

        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            down(away)
            moveTo(away + Offset(viewConfiguration.touchSlop * 4f, 1f))
            up()
        }
        composeRule.runOnIdle {
            assertTrue(review.added.isEmpty())
            assertEquals(listOf(first), review.regions)
        }
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()
    }

    @Test
    fun gestureTakenOverByTheSystemAddsAndSelectsNothing() {
        val review = Review(listOf(first))
        show(review)
        val from = imagePoint(100.5f, 40.5f)
        val to = imagePoint(180.5f, 90.5f)
        val onArea = imagePoint(50f, 20f)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            down(from)
            moveTo(to)
            cancel()
        }
        composeRule.runOnIdle { assertTrue(review.added.isEmpty()) }

        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            down(onArea)
            cancel()
        }
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()

        // The same drag adds an area once it is released normally.
        composeRule.mainClock.advanceTimeBy(1_000)
        drag(from, to)
        composeRule.runOnIdle { assertEquals(listOf(Rect(100, 40, 181, 91)), review.added) }
    }

    @Test
    fun regionsWithoutImagePixelsAreNotShownAndDoNotAllowSaving() {
        val review = Review(listOf(Rect(0, 0, 0, 0), Rect(500, 500, 600, 600), Rect(90, 40, 60, 20)))
        show(review)
        for (index in 0..2) composeRule.onNodeWithTag("redaction-mask-$index").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_required))
        composeRule.onNodeWithTag("redaction-save").assertIsNotEnabled()

        // A region that only partly leaves the image still hides the part inside it.
        composeRule.runOnIdle { review.regions = review.regions + Rect(-50, -50, 40, 40) }
        composeRule.onNodeWithTag("redaction-mask-3").assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(areaCount(1))
        composeRule.onNodeWithTag("redaction-save").assertIsEnabled()

        // Removal reports the caller's index, not the position among the visible areas.
        composeRule.onNodeWithTag("redaction-mask-3").performClick()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_position, 1, 1))
        composeRule.onNodeWithTag("redaction-remove").performClick()
        composeRule.runOnIdle { assertEquals(listOf(3), review.removed) }
    }

    @Test
    fun twoFingersZoomWithoutMarkingAndOneFingerStillMarksImagePixels() {
        val review = Review(emptyList())
        show(review)
        val unzoomed = viewport()
        composeRule.onNodeWithTag("redaction-zoom-reset").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            pinch(
                start0 = center - Offset(width / 10f, 0f),
                end0 = center - Offset(width / 3f, 0f),
                start1 = center + Offset(width / 10f, 0f),
                end1 = center + Offset(width / 3f, 0f),
            )
        }
        composeRule.onNodeWithTag("redaction-zoom-reset").assertIsDisplayed()
        composeRule.runOnIdle { assertTrue(review.added.isEmpty()) }

        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            down(center - Offset(width / 5f, height / 5f))
            moveTo(center + Offset(width / 5f, height / 5f))
            up()
        }
        composeRule.runOnIdle {
            val area = review.added.single()
            assertTrue("$area should surround the image center", area.contains(100, 50))
            assertTrue("$area should lie inside the image", Rect(0, 0, 200, 100).contains(area))
            // The same drag covers fewer image pixels once the view is enlarged.
            assertTrue("$area should be narrower than an unzoomed drag", area.width() < unzoomed.width * 0.4f / unzoomed.scale / 2f)
        }

        composeRule.onNodeWithTag("redaction-zoom-reset").performClick()
        composeRule.onNodeWithTag("redaction-zoom-reset").assertDoesNotExist()
    }

    @Test
    fun doubleTapTogglesZoomWithoutChangingTheSelectionOrTheAreas() {
        val review = Review(listOf(Rect(50, 25, 150, 75)))
        show(review)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput { doubleClick(center) }
        composeRule.onNodeWithTag("redaction-zoom-reset").assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()

        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput { doubleClick(center) }
        composeRule.onNodeWithTag("redaction-zoom-reset").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-remove").assertDoesNotExist()
        composeRule.runOnIdle { assertTrue(review.added.isEmpty() && review.removed.isEmpty()) }
    }

    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun areasCanBeSelectedAndRemovedThroughAccessibilityActions() {
        val review = Review(listOf(first, second))
        show(review)
        composeRule.onNodeWithTag("redaction-canvas")
            .assertContentDescriptionEquals(string(R.string.redaction_review_image_description, 200, 100))
        composeRule.onNodeWithTag("redaction-mask-0")
            .assertContentDescriptionEquals(string(R.string.redaction_review_area_position, 1, 2))
            .assertIsNotSelected()
        composeRule.onNodeWithTag("redaction-mask-1")
            .assertContentDescriptionEquals(string(R.string.redaction_review_area_position, 2, 2))
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithTag("redaction-mask-1").assertIsSelected()

        composeRule.onNodeWithTag("redaction-mask-0").performCustomAccessibilityActionWithLabel(string(R.string.main_remove))
        composeRule.runOnIdle {
            assertEquals(listOf(0), review.removed)
            assertEquals(listOf(second), review.regions)
        }
        composeRule.onNodeWithTag("redaction-mask-0")
            .assertContentDescriptionEquals(string(R.string.redaction_review_area_position, 1, 1))
            .assertIsNotSelected()
    }

    @Test
    fun areasAreOpaqueBlackOverTheWholeFittedImageInLightTheme() = assertAreasRenderAsExported(ThemeMode.LIGHT)

    @Test
    fun areasAreOpaqueBlackOverTheWholeFittedImageInDarkTheme() = assertAreasRenderAsExported(ThemeMode.DARK)

    @Test
    fun portraitStacksTheImageAboveTheReviewPanel() {
        show(Review(listOf(first)), size = DpSize(360.dp, 720.dp))
        val screen = bounds("redaction-screen")
        val canvas = bounds("redaction-canvas")
        val notice = bounds("redaction-notice")
        val save = bounds("redaction-save")
        assertTrue(canvas.bottom <= notice.top && notice.bottom <= save.top)
        assertEquals(screen.width, canvas.width, 1f)
        assertTrue("The image should keep a large share of the screen", canvas.height > screen.height * 0.35f)
        composeRule.onNodeWithTag("redaction-mask-0").assertIsDisplayed()
        composeRule.onNodeWithTag("redaction-hint").assertIsDisplayed()
    }

    @Test
    fun landscapePutsTheReviewPanelBesideTheImage() {
        show(Review(listOf(first)), size = DpSize(720.dp, 360.dp))
        val screen = bounds("redaction-screen")
        val canvas = bounds("redaction-canvas")
        val notice = bounds("redaction-notice")
        val save = bounds("redaction-save")
        assertTrue(canvas.right <= notice.left && canvas.right <= save.left && notice.bottom <= save.top)
        assertEquals(screen.height, canvas.height, 1f)
        assertTrue("The image should keep a large share of the screen", canvas.width > screen.width * 0.45f)
        composeRule.onNodeWithTag("redaction-mask-0").assertIsDisplayed()
    }

    @Test
    fun stylePickerAnnouncesSelectionAndRemembersPresetsAcrossMaskEdits() {
        val review = Review(listOf(first, second))
        show(review, size = DpSize(360.dp, 720.dp))
        listOf("redaction-notice", "redaction-status", "redaction-style-picker", "redaction-hint", "redaction-mask-0")
            .forEach { composeRule.onNodeWithTag(it).assertIsDisplayed() }
        composeRule.onNodeWithTag("redaction-style-picker").assertContentDescriptionEquals(string(R.string.redaction_review_style_label))
        composeRule.onNodeWithTag("redaction-style-presets").assertContentDescriptionEquals(string(R.string.redaction_review_style_presets_description))
        RedactionCategory.entries.forEach {
            val node = category(it).assertContentDescriptionEquals(string(it.labelRes))
            if (it == RedactionCategory.SOLID) node.assertIsSelected() else node.assertIsNotSelected()
        }
        preset("solid_black").assertIsSelected().assertContentDescriptionEquals(string(R.string.redaction_review_style_solid_black))
        composeRule.onNodeWithTag("redaction-mask-0").performClick()
        preset("solid_blue").performClick()
        category(RedactionCategory.BLUR).performClick().assertIsSelected()
        preset("blur_medium").assertIsSelected().assertContentDescriptionEquals(string(R.string.redaction_review_style_blur_medium_description))
        preset("blur_mosaic").performScrollTo().performClick().assertIsSelected()
        composeRule.onNodeWithTag("redaction-mask-0").assertIsSelected()
        composeRule.onNodeWithTag("redaction-remove").performClick()

        category(RedactionCategory.CUTE).performClick().assertIsSelected()
        preset("cute_blue_dots").assertIsSelected()
        preset("cute_pencil_scribble").performScrollTo()
            .assertContentDescriptionEquals(string(R.string.redaction_review_style_cute_pencil_scribble))
        preset("cute_cream_hearts").performScrollTo().performClick().assertIsSelected()
        category(RedactionCategory.BLUR).performClick()
        preset("blur_mosaic").assertIsSelected()
        category(RedactionCategory.CUTE).performClick()
        preset("cute_cream_hearts").assertIsSelected()
        category(RedactionCategory.SOLID).performClick()
        preset("solid_blue").assertIsSelected()
        composeRule.onNodeWithTag("redaction-undo").performClick()
        composeRule.runOnIdle { assertEquals(listOf(second, first), review.regions) }

        composeRule.runOnIdle { review.style = checkNotNull(RedactionStyleRegistry.findById("blur_light")) }
        category(RedactionCategory.SOLID).performClick()
        category(RedactionCategory.BLUR).performClick()
        preset("blur_light").assertIsSelected()
    }

    @Test
    fun solidPresetsPaintExactColorsOnlyWithinTheMask() {
        bitmap.eraseColor(Color.MAGENTA)
        val original = showPreviewArea()
        for ((id, color) in listOf("solid_white" to Color.WHITE, "solid_red" to 0xFFE53935.toInt(),
            "solid_blue" to 0xFF1E88E5.toInt(), "solid_yellow" to 0xFFFDD835.toInt())) {
            preset(id).performScrollTo().performClick()
            val palette = checkPreview(original)
            assertEquals(id, setOf(color), palette)
        }
    }

    @Test
    fun blurSmoothsAndMosaicBlocksTheEdgeWithoutChangingSurroundingPixels() {
        bitmap.eraseColor(Color.MAGENTA)
        paintPreviewEdge(Color.BLACK, Color.WHITE)
        val original = showPreviewArea()
        category(RedactionCategory.BLUR).performClick()
        for (id in listOf("blur_light", "blur_medium", "blur_heavy", "blur_mosaic")) {
            preset(id).performScrollTo().performClick()
            val pixels = previewPixels()
            checkOutside(original, pixels)
            val left = colorAt(pixels, 92f, 50f)
            val right = colorAt(pixels, 98f, 50f)
            assertTrue("$id should mix the two sides", Color.red(left) in 1..254 && Color.red(right) in 1..254)
            if (id == "blur_mosaic") assertEquals("Same mosaic block", left, right)
            else assertTrue("$id should have a smooth transition", Color.red(left) < Color.red(right))
            assertEquals(Color.BLACK, colorAt(pixels, 48f, 50f))
            assertEquals(Color.WHITE, colorAt(pixels, 150f, 50f))
        }
    }

    @Test
    fun translucentMosaicCompositesOntoTheCheckerInsideTheMask() {
        bitmap.eraseColor(Color.TRANSPARENT)
        paintPreviewEdge(Color.RED, Color.TRANSPARENT)
        val original = showPreviewArea()
        category(RedactionCategory.BLUR).performClick()
        preset("blur_mosaic").performScrollTo().performClick()
        val pixels = previewPixels()
        checkOutside(original, pixels)
        // Both source pixels are in the same half-red / half-transparent block.
        // The checker contributes green and blue even on the originally opaque red side.
        for (x in listOf(92f, 98f)) {
            val color = colorAt(pixels, x, 50f)
            assertEquals(255, Color.alpha(color))
            assertTrue("Expected half of a gray or white checker tile at $x", Color.green(color) in 99..130)
            assertEquals(Color.green(color), Color.blue(color))
            assertTrue(Color.red(color) - Color.green(color) in 125..131)
        }
    }

    @Test
    fun cutePresetsCoverTheMaskWithTheirOwnPalette() {
        bitmap.eraseColor(Color.GREEN)
        val original = showPreviewArea()
        category(RedactionCategory.CUTE).performClick()
        for ((id, colors) in listOf(
            "cute_blue_dots" to listOf(0xFF9FDED6.toInt(), Color.WHITE),
            "cute_pink_dots" to listOf(0xFFF6B8C8.toInt(), Color.WHITE),
            "cute_cream_hearts" to listOf(0xFFFFF6E8.toInt(), 0xFFE85D68.toInt()),
            "cute_cream_bandaid" to listOf(0xFFFBF0CC.toInt(), 0xFFF4D584.toInt(), 0xFFFFF9EC.toInt()),
            "cute_marker_scribble" to listOf(0xFFF6F1E6.toInt()),
            "cute_pencil_scribble" to listOf(0xFFF2ECE0.toInt()),
        )) {
            preset(id).performScrollTo().performClick()
            val palette = checkPreview(original, sourceColor = Color.GREEN)
            assertTrue("$id should show its background and motif", palette.containsAll(colors))
            if (id == "cute_pencil_scribble") assertGraphitePalette(palette)
            if (id == "cute_marker_scribble") {
                assertTrue("Marker fibers should produce several ink tones", palette.size >= 8)
                assertTrue("Marker turns should contain pooled charcoal ink",
                    palette.any { Color.red(it) < 55 && Color.green(it) < 58 && Color.blue(it) < 68 })
            }
        }
    }

    @Test
    fun draggingPreviewsTheCurrentStyleBeforeAddingTheMask() {
        bitmap.eraseColor(Color.MAGENTA)
        paintPreviewEdge(Color.BLACK, Color.WHITE)
        val review = Review(emptyList())
        show(review)
        val from = imagePoint(40.5f, 20.5f)
        val to = imagePoint(159.5f, 79.5f)
        val canvas = composeRule.onNodeWithTag("redaction-canvas")
        for (category in listOf(RedactionCategory.CUTE, RedactionCategory.BLUR)) {
            category(category).performClick()
            canvas.performTouchInput {
                down(from)
                moveTo(to)
            }
            val pixels = previewPixels()
            val color = colorAt(pixels, 92f, 50f)
            if (category == RedactionCategory.CUTE) {
                assertEquals(0xFF9FDED6.toInt(), color)
            } else {
                assertTrue(Color.red(color) in 1..254)
            }
            composeRule.runOnIdle { assertTrue(review.regions.isEmpty()) }
            canvas.performTouchInput { cancel() }
            assertEquals(Color.BLACK, colorAt(previewPixels(), 92f, 50f))
        }
    }

    @Test
    fun largeFilterUpgradesItsPreviewAndRecyclesOnlyDiscardedCacheEntries() {
        val source = Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888)
        val large = Rect(0, 0, source.width, source.height)
        val small = Rect(0, 0, 16, 8)
        val release = CountDownLatch(1)
        val fullRequests = AtomicInteger()
        lateinit var thumbnail: Bitmap
        lateinit var full: Bitmap
        lateinit var smallMask: Bitmap
        val medium = checkNotNull(RedactionStyleRegistry.findById("blur_medium"))
        val style = object : RedactionStyleRenderer by medium {
            override fun createMaskBitmap(source: Bitmap, sourceRect: Rect, maxLongSide: Int?): Bitmap {
                fun tile(color: Int) = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                return when {
                    sourceRect == small -> tile(Color.GREEN).also { smallMask = it }
                    maxLongSide != null -> tile(Color.RED).also { thumbnail = it }
                    else -> {
                        check(Looper.myLooper() != Looper.getMainLooper())
                        fullRequests.incrementAndGet()
                        check(release.await(15, TimeUnit.SECONDS))
                        tile(Color.BLUE).also { full = it }
                    }
                }
            }
        }
        val review = Review(listOf(large)).apply { this.style = style }
        try {
            show(review, source = source)
            assertEquals(Color.RED, previewPixels().let { it[it.width / 2, it.height / 2].toArgb() })
            composeRule.runOnIdle { review.regions = listOf(large, small) }
            composeRule.onNodeWithTag("redaction-mask-1").performClick()
            composeRule.onNodeWithTag("redaction-remove").performClick()
            composeRule.runOnIdle { assertTrue(smallMask.isRecycled && !thumbnail.isRecycled) }
        } finally {
            release.countDown()
        }
        composeRule.waitUntil(timeoutMillis = 10_000) { thumbnail.isRecycled }
        assertEquals(Color.BLUE, previewPixels().let { it[it.width / 2, it.height / 2].toArgb() })
        category(RedactionCategory.SOLID).performClick()
        composeRule.runOnIdle {
            assertTrue(full.isRecycled)
            assertEquals(1, fullRequests.get())
        }
    }

    @Test
    fun dragCommitsImmediatelyAndInksOnlyTheNewMask() {
        show(Review(emptyList()), animationsEnabled = { true })
        val original = previewPixels()
        composeRule.mainClock.autoAdvance = false
        dragPreviewArea()
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertExists()
        composeRule.onNodeWithTag("redaction-save").assertIsEnabled()
        composeRule.onNodeWithTag("redaction-status")
            .assertTextEquals(string(R.string.redaction_review_area_position, 1, 1))

        // At 95 ms (t ≈ 0.33, past the 0..0.28 drag veil), the nib is inside the lower-middle of
        // previewArea away from the right-edge turnaround where the unclipped 20 dp barrel overhangs.
        composeRule.mainClock.advanceTimeBy(95)
        val mid = previewPixels()
        assertPartialInk(mid)
        checkOutside(original, mid)
        composeRule.mainClock.advanceTimeBy(350)
        assertEquals(setOf(Color.BLACK), checkPreview(original))
    }

    @Test
    fun penRevealsTheCutePatternThroughTheStroke() {
        bitmap.eraseColor(Color.GREEN)
        val review = Review(emptyList()).apply { style = checkNotNull(RedactionStyleRegistry.findById("cute_blue_dots")) }
        show(review, animationsEnabled = { true })
        val original = previewPixels()
        composeRule.mainClock.autoAdvance = false
        dragPreviewArea()
        frame()
        // Same mid-stroke window as above: inside previewArea so the unclipped nib barrel stays in bounds.
        composeRule.mainClock.advanceTimeBy(95)
        val mid = previewPixels()
        assertPartialInk(mid, ink = 0xFF9FDED6.toInt(), imageColor = Color.GREEN)
        checkOutside(original, mid)
        composeRule.mainClock.advanceTimeBy(350)
        val palette = checkPreview(original)
        assertTrue(palette.containsAll(listOf(0xFF9FDED6.toInt(), Color.WHITE)) && Color.GREEN !in palette)
    }

    @Test
    fun removingImmediatelyClearsTheActionAndWipesBackToTheImage() {
        val review = Review(emptyList())
        show(review, animationsEnabled = { true })
        val original = previewPixels()
        composeRule.runOnIdle { review.regions = listOf(previewArea) }
        selectFirst()
        composeRule.mainClock.autoAdvance = false
        act("redaction-remove")
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-status").assertTextEquals(string(R.string.redaction_review_area_required))
        composeRule.onNodeWithTag("redaction-save").assertIsNotEnabled()
        composeRule.mainClock.advanceTimeBy(115)
        assertPartialInk(previewPixels())
        composeRule.mainClock.advanceTimeBy(350)
        assertSameCanvas(original, previewPixels())
    }

    @Test
    fun undoCancelsTheWipeAndStartsAFreshPenStroke() {
        val review = Review(emptyList())
        show(review, animationsEnabled = { true })
        val original = previewPixels()
        composeRule.runOnIdle { review.regions = listOf(previewArea) }
        selectFirst()
        composeRule.mainClock.autoAdvance = false
        act("redaction-remove")
        frame()
        composeRule.mainClock.advanceTimeBy(115)
        assertPartialInk(previewPixels())

        act("redaction-undo")
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertExists()
        // Undo has no drag veil. At its origin neither the old wipe nor its tools remain.
        assertSameCanvas(original, previewPixels())
        composeRule.mainClock.advanceTimeBy(95)
        assertPartialInk(previewPixels())
        composeRule.mainClock.advanceTimeBy(350)
        assertEquals(setOf(Color.BLACK), checkPreview(original))
    }

    @Test
    fun disabledAnimationsSettleOnTheFirstRenderedFrame() = assertImmediateEdits(enabled = false, scale = 1f)

    @Test
    fun zeroDurationScaleSettlesOnTheFirstRenderedFrame() = assertImmediateEdits(enabled = true, scale = 0f)

    private fun assertImmediateEdits(enabled: Boolean, scale: Float) {
        durationScale.scaleFactor = scale
        show(Review(emptyList()), animationsEnabled = { enabled })
        val original = previewPixels()
        composeRule.mainClock.autoAdvance = false
        dragPreviewArea()
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertExists()
        assertEquals(setOf(Color.BLACK), checkPreview(original))
        frame()
        act("redaction-remove")
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertDoesNotExist()
        assertSameCanvas(original, previewPixels())
    }

    @Test
    fun changingThePresetDuringAWipeRetainsItsFilteredBitmapUntilTheLastFrame() {
        val mosaic = checkNotNull(RedactionStyleRegistry.findById("blur_mosaic"))
        val requests = AtomicInteger()
        lateinit var filtered: Bitmap
        val style = object : RedactionStyleRenderer by mosaic {
            override fun createMaskBitmap(source: Bitmap, sourceRect: Rect, maxLongSide: Int?): Bitmap {
                requests.incrementAndGet()
                return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.BLUE)
                    filtered = it
                }
            }
        }
        val review = Review(listOf(previewArea)).apply { this.style = style }
        show(review, animationsEnabled = { true })
        selectFirst()
        composeRule.mainClock.autoAdvance = false
        act("redaction-remove")
        frame()
        composeRule.runOnIdle { review.style = RedactionStyleRegistry.defaultStyle }
        frame()
        composeRule.mainClock.advanceTimeBy(80)
        assertPartialInk(previewPixels(), Color.BLUE)
        composeRule.runOnIdle { assertTrue(!filtered.isRecycled) }
        composeRule.mainClock.advanceTimeBy(350)
        composeRule.runOnIdle {
            assertTrue(filtered.isRecycled)
            assertEquals(1, requests.get())
        }
    }

    @Test
    fun rejectedRemovalsAndAddsKeepSelectionUndoAndPixelsIntact() {
        val review = Review(emptyList())
        show(review, animationsEnabled = { true })
        val original = previewPixels()
        composeRule.runOnIdle { review.regions = listOf(previewArea) }
        selectFirst()

        // A rejected remove must not play a phantom eraser wipe, clear selection, or expose Undo.
        review.rejectEdits = true
        composeRule.mainClock.autoAdvance = false
        act("redaction-remove")
        frame()
        composeRule.mainClock.advanceTimeBy(115)
        composeRule.onNodeWithTag("redaction-mask-0").assertIsSelected()
        composeRule.onNodeWithTag("redaction-undo").assertDoesNotExist()
        assertEquals(setOf(Color.BLACK), checkPreview(original))

        // Once the caller accepts removal again, removing works and starts the wipe cleanly.
        review.rejectEdits = false
        act("redaction-remove")
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-undo").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(80)
        assertPartialInk(previewPixels())

        // A rejected Undo must keep Undo visible and let the in-flight wipe finish cleanly.
        review.rejectEdits = true
        act("redaction-undo")
        frame()
        composeRule.onNodeWithTag("redaction-mask-0").assertDoesNotExist()
        composeRule.onNodeWithTag("redaction-undo").assertIsDisplayed()
        composeRule.mainClock.advanceTimeBy(350)
        assertSameCanvas(original, previewPixels())
    }

    @Test
    fun duplicateSameFrameRemoveClicksDeleteOnlyTheSelectedMask() {
        val review = Review(listOf(first, second))
        show(review, animationsEnabled = { true })
        selectFirst()
        composeRule.mainClock.autoAdvance = false
        act("redaction-remove")
        act("redaction-remove")
        frame()
        composeRule.runOnIdle {
            assertEquals(listOf(0), review.removed)
            assertEquals(listOf(second), review.regions)
        }
        composeRule.onNodeWithTag("redaction-mask-0").assertExists().assertIsNotSelected()
        composeRule.onNodeWithTag("redaction-mask-1").assertDoesNotExist()
    }

    private fun dragPreviewArea() = drag(imagePoint(40.5f, 20.5f), imagePoint(159.5f, 79.5f))

    private fun selectFirst() {
        act("redaction-mask-0")
        composeRule.onNodeWithTag("redaction-remove").assertIsDisplayed()
    }

    private fun act(tag: String) = composeRule.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.OnClick)

    private fun frame() = composeRule.mainClock.advanceTimeByFrame()

    private fun assertPartialInk(pixels: PixelMap, ink: Int = Color.BLACK, imageColor: Int = Color.WHITE) {
        val mask = viewport().toCanvas(IntRect(previewArea.left, previewArea.top, previewArea.right, previewArea.bottom))
        val interior = mask.deflate(with(composeRule.density) { 5.dp.toPx() })
        var covered = 0
        var revealed = 0
        for (y in interior.top.roundToInt() until interior.bottom.roundToInt()) {
            for (x in interior.left.roundToInt() until interior.right.roundToInt()) {
                when (pixels[x, y].toArgb()) {
                    ink -> covered++
                    imageColor -> revealed++
                }
            }
        }
        assertTrue("Expected both ink and original image inside the mask, got $covered and $revealed", covered > 20 && revealed > 20)
    }

    private fun assertSameCanvas(expected: PixelMap, actual: PixelMap) {
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (y in 0 until actual.height) for (x in 0 until actual.width) {
            if (expected[x, y] != actual[x, y]) assertEquals("Canvas pixel ($x,$y)", expected[x, y], actual[x, y])
        }
    }

    private fun category(category: RedactionCategory) =
        composeRule.onNodeWithTag("redaction-category-${category.name.lowercase()}")

    private fun preset(id: String) = composeRule.onNodeWithTag("redaction-style-$id")

    private fun previewPixels() = composeRule.onNodeWithTag("redaction-canvas").captureToImage().toPixelMap()

    private fun paintPreviewEdge(left: Int, right: Int) {
        // The edge at x = 95 bisects a ten-pixel mosaic block starting at x = 90.
        for (y in previewArea.top until previewArea.bottom) for (x in previewArea.left until previewArea.right) {
            bitmap.setPixel(x, y, if (x < 95) left else right)
        }
    }

    private fun showPreviewArea(): PixelMap {
        val review = Review(emptyList())
        show(review)
        val original = previewPixels()
        composeRule.runOnIdle { review.regions = listOf(previewArea) }
        return original
    }

    private fun checkOutside(original: PixelMap, pixels: PixelMap) {
        val rect = viewport().toCanvas(IntRect(previewArea.left, previewArea.top, previewArea.right, previewArea.bottom))
        assertEquals(original.width, pixels.width)
        assertEquals(original.height, pixels.height)
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            if (x + 1 <= rect.left || x >= rect.right || y + 1 <= rect.top || y >= rect.bottom) {
                val expected = original[x, y]
                val actual = pixels[x, y]
                if (expected != actual) assertEquals("Unmasked canvas pixel ($x,$y)", expected, actual)
            }
        }
    }

    private fun checkPreview(original: PixelMap, sourceColor: Int? = null): Set<Int> {
        val pixels = previewPixels()
        checkOutside(original, pixels)
        val mask = viewport().toCanvas(IntRect(previewArea.left, previewArea.top, previewArea.right, previewArea.bottom))
        if (sourceColor != null) {
            // Include the review outline in coverage, then sample the artwork inside the outline for its palette.
            for (y in ceil(mask.top).toInt() until floor(mask.bottom).toInt()) {
                for (x in ceil(mask.left).toInt() until floor(mask.right).toInt()) {
                    val pixel = pixels[x, y].toArgb()
                    if (Color.alpha(pixel) != 255 || pixel == sourceColor) {
                        throw AssertionError("Uncovered preview pixel at ($x,$y)")
                    }
                }
            }
        }
        val inset = with(composeRule.density) { 5.dp.toPx() }
        val inside = mask.deflate(inset)
        return buildSet {
            for (y in inside.top.roundToInt() until inside.bottom.roundToInt())
                for (x in inside.left.roundToInt() until inside.right.roundToInt()) add(pixels[x, y].toArgb())
        }
    }

    private fun colorAt(pixels: PixelMap, x: Float, y: Float): Int {
        val p = imagePoint(x, y)
        return pixels[p.x.roundToInt(), p.y.roundToInt()].toArgb()
    }

    private fun assertAreasRenderAsExported(theme: ThemeMode) {
        val area = IntRect(50, 25, 150, 75)
        show(Review(listOf(Rect(area.left, area.top, area.right, area.bottom))), theme = theme)
        val view = viewport()
        val image = view.imageRect
        assertTrue("The whole image must be visible", image.left >= 0f && image.top >= 0f && image.right <= view.width && image.bottom <= view.height)

        val pixels = composeRule.onNodeWithTag("redaction-canvas").captureToImage().toPixelMap()
        fun colorAt(point: Offset) = pixels[point.x.roundToInt(), point.y.roundToInt()].toArgb()
        val mask = view.toCanvas(area)
        val inset = mask.height / 4f
        val masked = listOf(
            mask.center,
            Offset(mask.left + inset, mask.top + inset),
            Offset(mask.right - inset, mask.top + inset),
            Offset(mask.left + inset, mask.bottom - inset),
            Offset(mask.right - inset, mask.bottom - inset),
        )
        val unmasked = listOf(
            Offset(mask.left - inset, mask.center.y),
            Offset(mask.right + inset, mask.center.y),
            Offset(mask.center.x, mask.top - inset),
            Offset(mask.center.x, mask.bottom + inset),
            Offset(image.left + inset, image.top + inset),
            Offset(image.right - inset, image.bottom - inset),
        )
        masked.forEach { assertEquals("Masked pixel at $it", Color.BLACK, colorAt(it)) }
        unmasked.forEach { assertEquals("Unmasked pixel at $it", Color.WHITE, colorAt(it)) }
    }

    private fun show(
        review: Review,
        size: DpSize? = null,
        theme: ThemeMode = ThemeMode.LIGHT,
        source: Bitmap = bitmap,
        animationsEnabled: () -> Boolean = ValueAnimator::areAnimatorsEnabled,
    ) {
        composeRule.setContent {
            context = LocalContext.current
            val screen: @Composable () -> Unit = {
                NatsukoTheme(theme) {
                    Surface {
                        SensitiveRedactionScreen(
                            bitmap = source,
                            regions = review.regions,
                            onAdd = {
                                review.added += Rect(it)
                                if (!review.rejectEdits) review.regions = review.regions + Rect(it)
                            },
                            onRemove = { index ->
                                review.removed += index
                                if (!review.rejectEdits) {
                                    review.regions = review.regions.filterIndexed { position, _ -> position != index }
                                }
                            },
                            onExport = { review.exports++ },
                            style = review.style,
                            onStyleChange = { review.style = it },
                            animationsEnabled = animationsEnabled,
                        )
                    }
                }
            }
            if (size == null) screen() else DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(size), screen)
        }
        composeRule.waitForIdle()
    }

    /** The unzoomed view the canvas uses, for turning image pixels into touch positions. */
    private fun viewport(): RedactionViewport {
        val size = composeRule.onNodeWithTag("redaction-canvas").fetchSemanticsNode().size
        val margin = with(composeRule.density) { RedactionCanvasMargin.toPx() }
        return RedactionViewport(bitmap.width, bitmap.height, size.width.toFloat(), size.height.toFloat(), margin)
    }

    private fun imagePoint(x: Float, y: Float): Offset = viewport().run {
        Offset(imageRect.left + x * scale, imageRect.top + y * scale)
    }

    private fun drag(from: Offset, to: Offset) {
        composeRule.onNodeWithTag("redaction-canvas").performTouchInput {
            down(from)
            moveTo(to)
            up()
        }
    }

    private fun bounds(tag: String) = composeRule.onNodeWithTag(tag).assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun string(id: Int, vararg arguments: Any): String = context.getString(id, *arguments)

    private fun areaCount(count: Int): String =
        context.resources.getQuantityString(R.plurals.redaction_review_area_count, count, count)
}
