package com.poppinzhang.natsuko

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.FeatureOrderPreferences
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureCategory
import com.poppinzhang.natsuko.model.FeatureOrder
import com.poppinzhang.natsuko.ui.HomeScreen
import com.poppinzhang.natsuko.ui.NatsukoUiState
import com.poppinzhang.natsuko.ui.theme.NatsukoTheme
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HomeFeatureOrderWorkflowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences = FeatureOrderPreferences(context)
    private var originalOrder = FeatureOrder.default
    private val screenGeneration = mutableIntStateOf(0)
    private val openedFeatures = mutableListOf<Feature>()
    private val firstFeature = FeatureOrder.default.first()
    private val secondFeature = FeatureOrder.default[1]
    private val thirdFeature = FeatureOrder.default[2]
    private val lastFeature = FeatureOrder.default.last()

    @Before
    fun resetOrder() {
        originalOrder = preferences.read()
        preferences.write(FeatureOrder.default)
    }

    @After
    fun restoreOrder() {
        composeRule.mainClock.autoAdvance = true
        preferences.write(originalOrder)
    }

    @Test
    fun allCategoriesAndToolsAreReachableOnTheHomeScreen() {
        showHome()
        val list = composeRule.onNodeWithTag("home-list")
        for (category in FeatureCategory.entries) {
            val heading = context.getString(category.titleRes)
            list.performScrollToNode(hasText(heading))
            composeRule.onNodeWithText(heading).assertIsDisplayed()
            for (feature in FeatureOrder.default.filter { it.category == category }) {
                list.performScrollToNode(hasTestTag(tag(feature)))
                featureNode(feature).performClick()
            }
        }
        composeRule.runOnIdle { assertEquals(FeatureOrder.default, openedFeatures) }
    }

    @Test
    fun titlesFitOnANarrowScreenAtLargeFontScale() {
        showHome(maxWidth = 320.dp, fontScale = 1.8f)
        for (feature in FeatureOrder.default) {
            val card = hasTestTag(tag(feature))
            composeRule.onNodeWithTag("home-list").performScrollToNode(card)
            val title = composeRule.onNode(
                hasAnyAncestor(card) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            )
            val layouts = mutableListOf<TextLayoutResult>()
            title.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertFalse("Title for $feature overflows: ${layout.layoutInput.text}, size=${layout.size}, " +
                "content=${layout.multiParagraph.width}x${layout.multiParagraph.height}", layout.hasVisualOverflow)
        }
    }

    @Test
    fun imageToolsShareRowsWithSeparateTouchTargets() {
        showHome()
        val first = bounds(tag(firstFeature))
        val second = bounds(tag(secondFeature))
        val third = bounds(tag(thirdFeature))
        val fourth = bounds(tag(FeatureOrder.default[3]))

        assertTrue(abs(first.top - second.top) < 2f)
        assertTrue(first.right < second.left)
        assertTrue(third.top > first.bottom)
        assertTrue(abs(third.top - fourth.top) < 2f)
        val minimumTouchSize = 48f * context.resources.displayMetrics.density
        for (card in listOf(first, second, third, fourth)) {
            assertTrue(card.width >= minimumTouchSize && card.height >= minimumTouchSize)
        }
    }

    @Test
    fun tappingCardsInEitherColumnOpensTheirFeature() {
        showHome()
        featureNode(firstFeature).performTouchInput {
            down(center)
            up()
        }
        featureNode(secondFeature).performTouchInput {
            down(center)
            up()
        }

        composeRule.runOnIdle {
            assertEquals(listOf(firstFeature, secondFeature), openedFeatures)
            assertEquals(FeatureOrder.default, preferences.read())
        }
    }

    @Test
    fun ordinarySwipeScrollsWithoutReorderingOrOpeningAFeature() {
        showHome(maxHeight = 420.dp)
        val viewport = bounds("home-list")
        val start = bounds(tag(secondFeature)).center - viewport.topLeft
        val end = Offset(start.x, 20f)

        composeRule.onNodeWithTag("home-list").performTouchInput {
            down(start)
            for (step in 1..8) moveTo(start + (end - start) * (step / 8f), delayMillis = 20)
            up()
        }

        composeRule.runOnIdle {
            assertEquals(FeatureOrder.default, preferences.read())
            assertTrue(openedFeatures.isEmpty())
        }
        // The gesture must actually scroll, rather than merely leave the stored order unchanged.
        assertTrue(
            composeRule.onNodeWithTag("home-list").fetchSemanticsNode().config[
                SemanticsProperties.VerticalScrollAxisRange
            ].value() > 0f,
        )
    }

    @Test
    fun longPressDragReordersAcrossColumnsAndRowsAndPersistsWithoutOpening() {
        showHome()
        dragFirstOntoSecond(cancelGesture = false)
        val afterHorizontalSwap = swappedFirstTwo()

        assertEquals(afterHorizontalSwap, FeatureOrderPreferences(context).read())
        assertTrue(openedFeatures.isEmpty())
        assertLeftOf(afterHorizontalSwap[0], afterHorizontalSwap[1])

        // Drag the top-right tile diagonally onto the next row.
        val viewport = bounds("home-list")
        val start = bounds(tag(firstFeature)).center - viewport.topLeft
        val target = bounds(tag(thirdFeature)).center - viewport.topLeft
        performHeldDrag(firstFeature, start, target)

        val expected = FeatureOrder.move(afterHorizontalSwap, firstFeature, thirdFeature)
        assertEquals(expected, FeatureOrderPreferences(context).read())
        assertTrue(openedFeatures.isEmpty())

        recreateHome()
        assertEquals(expected, preferences.read())
        assertLeftOf(expected[0], expected[1])
        assertAbove(expected[0], expected[2])
        assertLeftOf(expected[2], expected[3])
    }

    @Test
    fun droppingAcrossASectionHeaderKeepsTheChosenPositionAfterRelease() {
        showHome()
        val moving = Feature.COPY_LOCATION
        val target = Feature.IMAGES_TO_PDF
        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag(tag(target)))
        val origin = bounds("home-list").topLeft
        performHeldDrag(moving, bounds(tag(moving)).center - origin, bounds(tag(target)).center - origin,
            holdAtEndMillis = 400)
        val expected = FeatureOrder.move(FeatureOrder.default, moving, target)
        assertEquals(expected, preferences.read())
        recreateHome()
        val position = context.getString(R.string.home_feature_position, expected.indexOf(moving) + 1, expected.size)
        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag(tag(moving)))
        assertEquals(position, featureNode(moving).fetchSemanticsNode().config[SemanticsProperties.StateDescription])
    }

    @Test
    fun cancellingADragRestoresThePreviousOrder() {
        showHome()
        dragFirstOntoSecond(cancelGesture = true)

        assertEquals(FeatureOrder.default, preferences.read())
        assertTrue(openedFeatures.isEmpty())
        assertLeftOf(firstFeature, secondFeature)
        recreateHome()
        assertLeftOf(firstFeature, secondFeature)
    }

    @Test
    fun accessibilityMovesPersistAndRespectFirstAndLastBoundaries() {
        showHome()
        val earlier = context.getString(R.string.main_move_earlier)
        val later = context.getString(R.string.main_move_later)
        assertEquals(listOf(later), actionLabels(firstFeature))

        performMove(firstFeature, later)
        assertEquals(swappedFirstTwo(), preferences.read())
        recreateHome()
        assertLeftOf(secondFeature, firstFeature)
        assertEquals(listOf(earlier, later), actionLabels(firstFeature))

        performMove(firstFeature, earlier)
        assertEquals(FeatureOrder.default, preferences.read())
        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag(tag(lastFeature)))
        assertEquals(listOf(earlier), actionLabels(lastFeature))
        assertTrue(openedFeatures.isEmpty())
    }

    @Test
    fun holdingDraggedCardAtBottomScrollsAcrossCategoriesToTheEnd() {
        showHome(maxHeight = 420.dp)
        val viewport = bounds("home-list")
        val start = bounds(tag(firstFeature)).center - viewport.topLeft
        val edge = Offset(start.x, viewport.height - 4f)
        // Keep the finger still at the edge: scrolling must continue without new move events.
        performHeldDrag(firstFeature, start, edge, holdAtEndMillis = 6_000)

        val expected = FeatureOrder.default.drop(1) + firstFeature
        assertEquals(expected, preferences.read())
        assertTrue(openedFeatures.isEmpty())
        recreateHome()
        assertLeftOf(secondFeature, thirdFeature)
        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag(tag(firstFeature)))
        assertFalse(actionLabels(firstFeature).contains(context.getString(R.string.main_move_later)))
    }

    @Test
    fun holdingDraggedCardAtTopScrollsAcrossCategoriesToTheBeginning() {
        showHome(maxHeight = 420.dp)
        composeRule.onNodeWithTag("home-list").performScrollToNode(hasTestTag(tag(lastFeature)))
        val viewport = bounds("home-list")
        val start = bounds(tag(lastFeature)).center - viewport.topLeft
        val edge = Offset(start.x, 4f)
        // This also checks that top content padding does not prevent edge scrolling.
        performHeldDrag(lastFeature, start, edge, holdAtEndMillis = 6_000)

        val expected = listOf(lastFeature) + FeatureOrder.default.dropLast(1)
        assertEquals(expected, preferences.read())
        assertTrue(openedFeatures.isEmpty())
        recreateHome()
        assertAbove(lastFeature, firstFeature)
        assertFalse(actionLabels(lastFeature).contains(context.getString(R.string.main_move_earlier)))
    }

    private fun showHome(maxHeight: Dp? = null, maxWidth: Dp = Dp.Infinity, fontScale: Float? = null) {
        composeRule.setContent {
            NatsukoTheme {
                key(screenGeneration.intValue) {
                    val density = LocalDensity.current
                    val box = Modifier.widthIn(max = maxWidth).fillMaxWidth()
                    Box(if (maxHeight == null) box else box.height(maxHeight)) {
                        CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                            HomeScreen(
                                state = NatsukoUiState(),
                                onFeature = openedFeatures::add,
                                onSettings = {},
                                onResults = {},
                                onAbout = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun recreateHome() {
        // Dispose all remembered screen state so the new screen has to read the persisted order.
        composeRule.runOnIdle { screenGeneration.intValue += 1 }
        composeRule.waitForIdle()
    }

    private fun dragFirstOntoSecond(cancelGesture: Boolean) {
        val viewport = bounds("home-list")
        val first = bounds(tag(firstFeature))
        val second = bounds(tag(secondFeature))
        val start = first.center - viewport.topLeft
        val end = second.center - viewport.topLeft
        performHeldDrag(firstFeature, start, end, cancelGesture = cancelGesture)
    }

    private fun performHeldDrag(
        feature: Feature,
        start: Offset,
        end: Offset,
        holdAtEndMillis: Long = 0,
        cancelGesture: Boolean = false,
    ) {
        composeRule.mainClock.autoAdvance = false
        var pointerDown = false
        try {
            // Flush down separately so the v2 test dispatcher starts the long-press timeout.
            composeRule.onNodeWithTag("home-list").performTouchInput { down(start) }
            pointerDown = true
            composeRule.mainClock.advanceTimeBy(1_000)
            val position = context.getString(
                R.string.home_feature_position,
                preferences.read().indexOf(feature) + 1,
                FeatureOrder.default.size,
            )
            assertEquals(
                "The long press must activate dragging before movement begins",
                context.getString(R.string.home_feature_dragging, position),
                featureNode(feature).fetchSemanticsNode().config[SemanticsProperties.StateDescription],
            )
            for (step in 1..8) {
                composeRule.onNodeWithTag("home-list").performTouchInput {
                    moveTo(start + (end - start) * (step / 8f), delayMillis = 50)
                }
                // Allow the keyed grid to lay out each move before the next pointer event.
                composeRule.mainClock.advanceTimeBy(64)
            }
            if (holdAtEndMillis > 0) composeRule.mainClock.advanceTimeBy(holdAtEndMillis)
            composeRule.onNodeWithTag("home-list").performTouchInput {
                if (cancelGesture) cancel() else up()
            }
            pointerDown = false
        } finally {
            if (pointerDown) composeRule.onNodeWithTag("home-list").performTouchInput { cancel() }
            composeRule.mainClock.autoAdvance = true
        }
        composeRule.waitForIdle()
    }

    private fun performMove(feature: Feature, label: String) {
        val action = featureNode(feature).fetchSemanticsNode().config[SemanticsActions.CustomActions]
            .single { it.label == label }
        composeRule.runOnIdle { assertTrue(action.action()) }
        composeRule.waitForIdle()
    }

    private fun actionLabels(feature: Feature) = featureNode(feature).fetchSemanticsNode()
        .config[SemanticsActions.CustomActions].map { it.label }

    private fun assertLeftOf(first: Feature, second: Feature) {
        val firstBounds = bounds(tag(first))
        val secondBounds = bounds(tag(second))
        assertTrue(abs(firstBounds.top - secondBounds.top) < 2f)
        assertTrue(firstBounds.left < secondBounds.left)
    }

    private fun assertAbove(first: Feature, second: Feature) {
        assertTrue(bounds(tag(first)).top < bounds(tag(second)).top)
    }

    private fun swappedFirstTwo() = FeatureOrder.default.toMutableList().apply {
        val first = removeAt(0)
        add(1, first)
    }

    private fun featureNode(feature: Feature) = composeRule.onNodeWithTag(tag(feature), useUnmergedTree = true)

    private fun bounds(tag: String): Rect = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
        .fetchSemanticsNode().boundsInRoot

    private fun tag(feature: Feature) = when (feature) {
        Feature.DOWNLOAD_TWITTER_VIDEO -> "home-download-twitter"
        Feature.IMAGE_ADJUSTMENT -> "home-image-adjustment"
        Feature.COPY_LOCATION -> "home-copy-location"
        else -> "home-feature-${feature.name}"
    }
}
