package com.poppinzhang.natsuko.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureOrderTest {
    private val custom = FeatureOrder.default.groupBy(Feature::category).values.flatMap { it.reversed() }

    @Test
    fun freshInstallGroupsEveryFeatureOnceByTask() {
        val groups = mapOf(
            FeatureCategory.IMAGE to listOf(
                Feature.IMAGE_MERGE,
                Feature.IMAGE_SPLIT,
                Feature.IMAGE_ADJUSTMENT,
                Feature.CROP_BLACK_BORDER,
                Feature.SENSITIVE_REDACTION,
                Feature.COPY_LOCATION,
                Feature.ADD_WATERMARK,
            ),
            FeatureCategory.PDF to listOf(Feature.IMAGES_TO_PDF, Feature.PDF_TO_IMAGES),
            FeatureCategory.VIDEO to listOf(Feature.VIDEO_TO_GIF),
            FeatureCategory.DOWNLOAD to listOf(Feature.DOWNLOAD_TWITTER_IMAGES, Feature.DOWNLOAD_TWITTER_VIDEO),
        )
        val order = FeatureOrder.restore(emptyList())
        assertEquals(groups.values.flatten(), order)
        assertEquals(groups, order.groupBy(Feature::category))
        assertEquals(Feature.entries.toSet(), order.toSet())
        assertEquals(Feature.entries.size, order.size)
    }

    @Test
    fun exactDefaultsFromEachEarlierFeatureSetUpgradeToGroupedOrder() {
        val first = listOf(
            "IMAGE_MERGE", "DOWNLOAD_TWITTER_VIDEO", "IMAGES_TO_PDF",
            "CROP_BLACK_BORDER", "IMAGE_ADJUSTMENT", "COPY_LOCATION",
        )
        val withDownloads = first + "DOWNLOAD_TWITTER_IMAGES"
        val withSplit = withDownloads + "IMAGE_SPLIT"
        val withRedaction = withSplit + "SENSITIVE_REDACTION"
        for (tools in listOf(first, withDownloads, withSplit, withRedaction)) {
            val ids = tools + listOf("PDF_TO_IMAGES", "VIDEO_TO_GIF")
            assertEquals(FeatureOrder.default, FeatureOrder.restoreLegacy(ids))
        }
    }

    @Test
    fun partialLegacyOrderPreservesKnownToolsEvenWhenTheyMatchAnOldDefaultPrefix() {
        val saved = listOf(Feature.IMAGE_MERGE, Feature.DOWNLOAD_TWITTER_VIDEO, Feature.IMAGES_TO_PDF)
        assertEquals(
            FeatureOrder.default.dropLast(2) + listOf(Feature.DOWNLOAD_TWITTER_VIDEO, Feature.DOWNLOAD_TWITTER_IMAGES),
            FeatureOrder.restoreLegacy(saved.map(Feature::name)),
        )
    }

    @Test
    fun savedOrderSurvivesRoundTripWithoutUsingEnumOrdinals() {
        val ids = custom.map(Feature::name)
        assertEquals(custom, FeatureOrder.restore(ids))
        assertEquals(custom, FeatureOrder.restoreLegacy(ids))
    }

    @Test
    fun interleavedCustomOrderRestoresWithinCategoriesAndAppendsMissingToolsToTheirCategory() {
        val ids = listOf(
            "DOWNLOAD_TWITTER_VIDEO", "COPY_LOCATION", "PDF_TO_IMAGES", "removed-feature", "IMAGE_ADJUSTMENT",
            "VIDEO_TO_GIF", "DOWNLOAD_TWITTER_IMAGES", "COPY_LOCATION", "", "IMAGE_SPLIT",
        )
        val expected = listOf(
            Feature.COPY_LOCATION, Feature.IMAGE_ADJUSTMENT, Feature.IMAGE_SPLIT,
            Feature.IMAGE_MERGE, Feature.CROP_BLACK_BORDER, Feature.SENSITIVE_REDACTION, Feature.ADD_WATERMARK,
            Feature.PDF_TO_IMAGES, Feature.IMAGES_TO_PDF,
            Feature.VIDEO_TO_GIF,
            Feature.DOWNLOAD_TWITTER_VIDEO, Feature.DOWNLOAD_TWITTER_IMAGES,
        )
        assertEquals(expected, FeatureOrder.restore(ids))
        assertEquals(expected, FeatureOrder.restoreLegacy(ids))
    }

    @Test
    fun customOrderSavedBeforeWatermarkingAppendsItToTheEndOfImageTools() {
        val saved = custom.filterNot { it == Feature.ADD_WATERMARK }
        val restored = FeatureOrder.restore(saved.map(Feature::name))
        val images = restored.filter { it.category == FeatureCategory.IMAGE }

        assertEquals(saved.filter { it.category == FeatureCategory.IMAGE } + Feature.ADD_WATERMARK, images)
        assertEquals(saved.filterNot { it.category == FeatureCategory.IMAGE }, restored.filterNot { it.category == FeatureCategory.IMAGE })
    }

    @Test
    fun unknownOnlyIdsFallBackToDefault() {
        assertEquals(FeatureOrder.default, FeatureOrder.restore(listOf("", "unknown", "0", "image_merge")))
    }

    @Test
    fun movesWithinACategoryShiftInterveningFeaturesAndLeaveTheInputUntouched() {
        val original = FeatureOrder.default.toList()
        val moved = FeatureOrder.move(original, Feature.IMAGE_MERGE, Feature.IMAGE_ADJUSTMENT)
        val expected = listOf(Feature.IMAGE_SPLIT, Feature.IMAGE_ADJUSTMENT, Feature.IMAGE_MERGE) + original.drop(3)
        assertEquals(expected, moved)
        assertEquals(original, FeatureOrder.move(moved, Feature.IMAGE_MERGE, Feature.IMAGE_SPLIT))
        assertEquals(FeatureOrder.default, original)
    }

    @Test
    fun crossCategoryMovesInEitherDirectionPreserveTheCustomOrder() {
        for ((before, after) in custom.zipWithNext().filter { (a, b) -> a.category != b.category }) {
            assertEquals(custom, FeatureOrder.move(custom, before, after))
            assertEquals(custom, FeatureOrder.move(custom, after, before))
        }
    }

    @Test
    fun moveToSamePositionKeepsCustomOrder() {
        assertEquals(custom, FeatureOrder.move(custom, Feature.IMAGES_TO_PDF, Feature.IMAGES_TO_PDF))
    }

    @Test
    fun moveNormalizesIncompleteOrderBeforeResolvingPositions() {
        val moved = FeatureOrder.move(listOf(Feature.IMAGE_MERGE, Feature.IMAGE_MERGE), Feature.COPY_LOCATION, Feature.IMAGE_MERGE)
        assertEquals(Feature.COPY_LOCATION, moved.first())
        assertEquals(Feature.entries.toSet(), moved.toSet())
        assertEquals(Feature.entries.size, moved.size)
    }
}
