package com.poppinzhang.natsuko.model

import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureOrderTest {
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
            saved + FeatureOrder.default.filterNot(saved::contains),
            FeatureOrder.restoreLegacy(saved.map(Feature::name)),
        )
    }

    @Test
    fun savedOrderSurvivesRoundTripWithoutUsingEnumOrdinals() {
        val custom = FeatureOrder.default.reversed()
        val ids = custom.map(Feature::name)
        assertEquals(custom, FeatureOrder.restore(ids))
        assertEquals(custom, FeatureOrder.restoreLegacy(ids))
    }

    @Test
    fun unknownAndDuplicateIdsAreDiscardedAndMissingFeaturesAreAppended() {
        val order = FeatureOrder.restore(listOf("VIDEO_TO_GIF", "removed-feature", "VIDEO_TO_GIF", "IMAGE_MERGE", ""))
        assertEquals(
            listOf(Feature.VIDEO_TO_GIF, Feature.IMAGE_MERGE) +
                FeatureOrder.default.filterNot { it in setOf(Feature.VIDEO_TO_GIF, Feature.IMAGE_MERGE) },
            order,
        )
        assertEquals(Feature.entries.size, order.size)
    }

    @Test
    fun unknownOnlyIdsFallBackToDefault() {
        assertEquals(FeatureOrder.default, FeatureOrder.restore(listOf("", "unknown", "0", "image_merge")))
    }

    @Test
    fun moveDownAcrossCategoriesShiftsInterveningFeaturesAndLeavesInputUntouched() {
        val original = FeatureOrder.default.toList()
        val moved = FeatureOrder.move(original, original.first(), original.last())
        assertEquals(original.drop(1) + original.first(), moved)
        assertEquals(FeatureOrder.default, original)
    }

    @Test
    fun moveUpAcrossCategoriesCanPlaceLastFeatureFirst() {
        val original = FeatureOrder.default
        assertEquals(
            listOf(original.last()) + original.dropLast(1),
            FeatureOrder.move(original, original.last(), original.first()),
        )
    }

    @Test
    fun moveToSamePositionKeepsCustomOrder() {
        val custom = FeatureOrder.default.reversed()
        assertEquals(custom, FeatureOrder.move(custom, Feature.IMAGES_TO_PDF, Feature.IMAGES_TO_PDF))
    }

    @Test
    fun moveNormalizesIncompleteOrderBeforeResolvingPositions() {
        val moved = FeatureOrder.move(listOf(Feature.IMAGE_MERGE, Feature.IMAGE_MERGE), Feature.VIDEO_TO_GIF, Feature.IMAGE_MERGE)
        assertEquals(Feature.VIDEO_TO_GIF, moved.first())
        assertEquals(Feature.entries.toSet(), moved.toSet())
        assertEquals(Feature.entries.size, moved.size)
    }
}
