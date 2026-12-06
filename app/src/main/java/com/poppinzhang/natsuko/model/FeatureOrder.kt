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

    /** Keep saved priorities within each category, with newly added tools at its end. */
    fun restore(ids: List<String>): List<Feature> {
        val restored = ids.mapNotNullTo(linkedSetOf(), featuresById::get)
        restored.addAll(default)
        return FeatureCategory.entries.flatMap { category -> restored.filter { it.category == category } }
    }

    /** Move [feature] to [target]'s current position, shifting intervening features one place. */
    fun move(order: List<Feature>, feature: Feature, target: Feature): List<Feature> {
        val normalized = restore(order.map(Feature::name))
        if (feature == target || feature.category != target.category) return normalized
        return normalized.toMutableList().apply {
            val targetIndex = indexOf(target)
            remove(feature)
            add(targetIndex, feature)
        }
    }
}
