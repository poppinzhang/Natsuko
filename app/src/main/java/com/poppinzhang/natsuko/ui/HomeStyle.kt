package com.poppinzhang.natsuko.ui

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.FeatureCategory

internal data class HomeSurfacePalette(
    val isDark: Boolean,
    val cardContainer: Color,
    val cardBorder: Color,
    val subtleDivider: Color,
)

internal data class HomeCategoryPalette(
    val accent: Color,
    val badgeContainer: Color,
)

internal data class HomeCategorySection(
    val category: FeatureCategory,
    val features: List<Feature>,
    val key: String,
    val isRepeatedCategory: Boolean,
)

internal fun ColorScheme.homeSurfacePalette(): HomeSurfacePalette {
    val isDark = surface.luminance() < 0.5f
    return if (isDark) {
        HomeSurfacePalette(
            isDark = true,
            cardContainer = lerp(surface, Color.White, 0.055f),
            cardBorder = Color.White.copy(alpha = 0.09f),
            subtleDivider = Color.White.copy(alpha = 0.08f),
        )
    } else {
        HomeSurfacePalette(
            isDark = false,
            cardContainer = lerp(Color.White, surfaceContainerLow, 0.35f),
            cardBorder = outlineVariant.copy(alpha = 0.52f),
            subtleDivider = outlineVariant.copy(alpha = 0.45f),
        )
    }
}

internal fun FeatureCategory.homePalette(surfacePalette: HomeSurfacePalette): HomeCategoryPalette {
    val accent = if (surfacePalette.isDark) {
        when (this) {
            FeatureCategory.IMAGE -> Color(0xFFDDB8EC)
            FeatureCategory.PDF -> Color(0xFFF2B0A2)
            FeatureCategory.VIDEO -> Color(0xFF8ED5DF)
            FeatureCategory.DOWNLOAD -> Color(0xFFA5C4F2)
        }
    } else {
        when (this) {
            FeatureCategory.IMAGE -> Color(0xFF6E4B7A)
            FeatureCategory.PDF -> Color(0xFF9A4D3E)
            FeatureCategory.VIDEO -> Color(0xFF256F7A)
            FeatureCategory.DOWNLOAD -> Color(0xFF3C5E8C)
        }
    }
    return HomeCategoryPalette(
        accent = accent,
        badgeContainer = accent.copy(alpha = if (surfacePalette.isDark) 0.16f else 0.105f),
    )
}

internal fun Feature.homeIcon(): ImageVector = when (this) {
    Feature.IMAGE_MERGE -> HomeIcons.ImageMerge
    Feature.CROP_BLACK_BORDER -> HomeIcons.CropBlackBorder
    Feature.IMAGE_ADJUSTMENT -> AdjustmentIcons.Crop
    Feature.IMAGE_SPLIT -> SplitIcons.Split
    Feature.SENSITIVE_REDACTION -> HomeIcons.SensitiveRedaction
    Feature.COPY_LOCATION -> HomeIcons.CopyLocation
    Feature.IMAGES_TO_PDF -> HomeIcons.ImagesToPdf
    Feature.PDF_TO_IMAGES -> HomeIcons.PdfToImages
    Feature.VIDEO_TO_GIF -> HomeIcons.VideoToGif
    Feature.DOWNLOAD_TWITTER_VIDEO -> HomeIcons.DownloadVideo
    Feature.DOWNLOAD_TWITTER_IMAGES -> HomeIcons.DownloadImages
}

@StringRes
internal fun Feature.homeTitleRes(): Int = when (this) {
    Feature.DOWNLOAD_TWITTER_VIDEO -> R.string.main_video_animation
    Feature.DOWNLOAD_TWITTER_IMAGES -> R.string.main_images
    else -> titleRes
}

internal fun homeFeatureTestTag(feature: Feature): String = when (feature) {
    Feature.DOWNLOAD_TWITTER_VIDEO -> "home-download-twitter"
    Feature.IMAGE_ADJUSTMENT -> "home-image-adjustment"
    Feature.COPY_LOCATION -> "home-copy-location"
    else -> "home-feature-${feature.name}"
}

/**
 * Partition the saved global order into contiguous category runs without reordering the user's
 * priorities. Default and within-category orders produce one section per category; cross-category
 * drags keep the promoted tool at its chosen position under its own labeled run header.
 */
internal fun buildHomeCategorySections(order: List<Feature>): List<HomeCategorySection> {
    if (order.isEmpty()) return emptyList()
    val sections = mutableListOf<HomeCategorySection>()
    val seenCounts = mutableMapOf<FeatureCategory, Int>()
    var currentCategory = order.first().category
    var currentFeatures = mutableListOf<Feature>()

    fun flush() {
        val occurrence = seenCounts.getOrDefault(currentCategory, 0)
        seenCounts[currentCategory] = occurrence + 1
        sections += HomeCategorySection(
            category = currentCategory,
            features = currentFeatures,
            key = "section-${currentCategory.name}-$occurrence",
            isRepeatedCategory = occurrence > 0,
        )
    }

    for (feature in order) {
        if (feature.category != currentCategory) {
            flush()
            currentCategory = feature.category
            currentFeatures = mutableListOf(feature)
        } else {
            currentFeatures += feature
        }
    }
    flush()
    return sections
}
