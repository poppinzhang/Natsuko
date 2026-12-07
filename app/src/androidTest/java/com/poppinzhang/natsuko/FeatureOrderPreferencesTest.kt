package com.poppinzhang.natsuko

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.poppinzhang.natsuko.data.FeatureOrderPreferences
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FeatureOrderPreferencesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val rawPreferences = context.getSharedPreferences("home_features", Context.MODE_PRIVATE)
    private val preferences = FeatureOrderPreferences(context)
    private val custom = FeatureOrder.default.groupBy(Feature::category).values.flatMap { it.reversed() }
    private var originalOrder: List<Feature> = emptyList()

    @Before
    fun saveOriginalOrder() {
        originalOrder = preferences.read()
    }

    @After
    fun restoreOriginalOrder() {
        preferences.write(originalOrder)
        instrumentation.waitForIdleSync()
    }

    @Test
    fun missingAndInvalidPreferencesUseDefault() {
        assertTrue(rawPreferences.edit().remove("order").commit())
        assertEquals(FeatureOrder.default, preferences.read())
        assertTrue(rawPreferences.edit().putInt("order", 42).commit())
        assertEquals(FeatureOrder.default, preferences.read())
    }

    @Test
    fun newPreferencesInstanceReadsSavedOrder() {
        preferences.write(custom)
        assertEquals(custom, FeatureOrderPreferences(context).read())
        assertEquals(custom.joinToString(",", prefix = "v2:") { it.name }, rawPreferences.getString("order", null))
    }

    @Test
    fun exactOldDefaultResetsOnlyForUnprefixedPreferences() {
        val oldDefault = listOf(
            Feature.IMAGE_MERGE, Feature.DOWNLOAD_TWITTER_VIDEO, Feature.IMAGES_TO_PDF,
            Feature.CROP_BLACK_BORDER, Feature.IMAGE_ADJUSTMENT, Feature.COPY_LOCATION,
            Feature.DOWNLOAD_TWITTER_IMAGES, Feature.IMAGE_SPLIT, Feature.SENSITIVE_REDACTION,
            Feature.PDF_TO_IMAGES, Feature.VIDEO_TO_GIF,
        )
        val ids = oldDefault.joinToString(",") { it.name }
        assertTrue(rawPreferences.edit().putString("order", ids).commit())
        assertEquals(FeatureOrder.default, preferences.read())
        assertTrue(rawPreferences.edit().putString("order", "v2:$ids").commit())
        // Image watermarking was added after the v2 format, so it joins the end of the image tools.
        val expected = (oldDefault + Feature.ADD_WATERMARK).sortedBy(Feature::category)
        assertEquals(expected, FeatureOrderPreferences(context).read())
        assertEquals(expected, preferences.write(oldDefault))
        assertEquals(expected, FeatureOrderPreferences(context).read())
        preferences.write(FeatureOrder.default)
        assertFalse(rawPreferences.contains("order"))
    }

    @Test
    fun incompleteInterleavedPreferencesRetainCustomOrderInEachGroup() {
        val ids = "PDF_TO_IMAGES,COPY_LOCATION,DOWNLOAD_TWITTER_VIDEO,deleted,COPY_LOCATION,IMAGE_SPLIT"
        val expected = listOf(
            Feature.COPY_LOCATION, Feature.IMAGE_SPLIT, Feature.IMAGE_MERGE,
            Feature.IMAGE_ADJUSTMENT, Feature.CROP_BLACK_BORDER, Feature.SENSITIVE_REDACTION, Feature.ADD_WATERMARK,
            Feature.PDF_TO_IMAGES, Feature.IMAGES_TO_PDF,
            Feature.VIDEO_TO_GIF,
            Feature.DOWNLOAD_TWITTER_VIDEO, Feature.DOWNLOAD_TWITTER_IMAGES,
        )
        for (prefix in listOf("", "v2:")) {
            assertTrue(rawPreferences.edit().putString("order", prefix + ids).commit())
            assertEquals(expected, FeatureOrderPreferences(context).read())
        }
    }

    @Test
    fun observerTracksAnotherInstanceUntilUnsubscribed() {
        val observed = mutableListOf<List<Feature>>()
        lateinit var unsubscribe: () -> Unit
        instrumentation.runOnMainSync {
            preferences.write(FeatureOrder.default)
            unsubscribe = preferences.observe(observed::add)
            FeatureOrderPreferences(context).write(custom)
        }
        try {
            instrumentation.waitForIdleSync()
            assertEquals(custom, observed.last())
            instrumentation.runOnMainSync { unsubscribe() }
            val notifications = observed.size
            instrumentation.runOnMainSync { preferences.write(FeatureOrder.default) }
            instrumentation.waitForIdleSync()
            assertEquals(notifications, observed.size)
        } finally {
            instrumentation.runOnMainSync { unsubscribe() }
        }
    }
}
