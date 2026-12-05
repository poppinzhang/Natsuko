package com.poppinzhang.natsuko

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.poppinzhang.natsuko.model.ThemeMode
import com.poppinzhang.natsuko.ui.RedactionCanvasMargin
import com.poppinzhang.natsuko.ui.RedactionViewport
import com.poppinzhang.natsuko.ui.SensitiveRedactionScreen
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SensitiveRedactionScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val bitmap = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    private val first = Rect(20, 10, 80, 30)
    private val second = Rect(100, 50, 180, 90)
    private lateinit var context: Context

    /** Stands in for the caller: owns the region list and records what the screen asks for. */
    private class Review(initial: List<Rect>) {
        var regions by mutableStateOf(initial)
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

    private fun show(review: Review, size: DpSize? = null, theme: ThemeMode = ThemeMode.LIGHT) {
        composeRule.setContent {
            context = LocalContext.current
            val screen: @Composable () -> Unit = {
                NatsukoTheme(theme) {
                    Surface {
                        SensitiveRedactionScreen(
                            bitmap = bitmap,
                            regions = review.regions,
                            onAdd = {
                                review.added += Rect(it)
                                review.regions = review.regions + Rect(it)
                            },
                            onRemove = { index ->
                                review.removed += index
                                review.regions = review.regions.filterIndexed { position, _ -> position != index }
                            },
                            onExport = { review.exports++ },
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
