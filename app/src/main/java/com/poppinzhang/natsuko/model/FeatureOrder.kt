package com.poppinzhang.natsuko.model

object FeatureOrder {
    /** Group by category, keeping the feature declaration order within each group. */
    val default: List<Feature> = FeatureCategory.entries.flatMap { category ->
        Feature.entries.filter { it.category == category }
    }
    private val featuresById = Feature.entries.associateBy(Feature::name)

    // Earlier versions inserted each new tool before the final PDF and video conversions.
    private val legacyDefaults = run {
        val firstTools = listOf(
            "IMAGE_MERGE", "DOWNLOAD_TWITTER_VIDEO", "IMAGES_TO_PDF",
            "CROP_BLACK_BORDER", "IMAGE_ADJUSTMENT", "COPY_LOCATION",
        )
        val additions = listOf("DOWNLOAD_TWITTER_IMAGES", "IMAGE_SPLIT", "SENSITIVE_REDACTION")
        val lastTools = listOf("PDF_TO_IMAGES", "VIDEO_TO_GIF")
        (0..additions.size).map { count -> firstTools + additions.take(count) + lastTools }
    }

    /** Match only complete historical defaults. An arbitrary partial order may be customized. */
    fun restoreLegacy(ids: List<String>): List<Feature> = if (ids in legacyDefaults) default else restore(ids)

    /** Keep known saved IDs once; append new features without disturbing the user's order. */
    fun restore(ids: List<String>): List<Feature> {
        val restored = ids.mapNotNull(featuresById::get).distinct()
        return restored + default.filterNot(restored::contains)
    }

    /** Move [feature] to [target]'s current position, shifting intervening features one place. */
    fun move(order: List<Feature>, feature: Feature, target: Feature): List<Feature> {
        val normalized = restore(order.map(Feature::name))
        if (feature == target) return normalized
        return normalized.toMutableList().apply {
            val targetIndex = indexOf(target)
            remove(feature)
            add(targetIndex, feature)
        }
    }
}
