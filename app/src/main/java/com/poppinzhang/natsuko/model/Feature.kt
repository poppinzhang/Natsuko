package com.poppinzhang.natsuko.model

import androidx.annotation.StringRes
import com.poppinzhang.natsuko.R

enum class FeatureCategory(@param:StringRes val titleRes: Int) {
    IMAGE(R.string.home_category_image),
    PDF(R.string.home_category_pdf),
    VIDEO(R.string.home_category_video),
    DOWNLOAD(R.string.home_category_download),
}

enum class Feature(
    val category: FeatureCategory,
    @param:StringRes val titleRes: Int,
    val folderName: String,
) {
    IMAGE_MERGE(FeatureCategory.IMAGE, R.string.feature_image_merge, "ImageMerge"),
    IMAGE_SPLIT(FeatureCategory.IMAGE, R.string.feature_image_split, "ImageSplit"),
    IMAGE_ADJUSTMENT(FeatureCategory.IMAGE, R.string.feature_image_adjustment, "ImageAdjustment"),
    CROP_BLACK_BORDER(FeatureCategory.IMAGE, R.string.feature_crop_black_border, "CropBlackBorder"),
    SENSITIVE_REDACTION(FeatureCategory.IMAGE, R.string.feature_sensitive_redaction, "SensitiveRedaction"),
    COPY_LOCATION(FeatureCategory.IMAGE, R.string.feature_copy_location, "CopyLocation"),
    ADD_WATERMARK(FeatureCategory.IMAGE, R.string.feature_add_watermark, "AddWatermark"),
    IMAGES_TO_PDF(FeatureCategory.PDF, R.string.feature_images_to_pdf, "ImagesToPdf"),
    PDF_TO_IMAGES(FeatureCategory.PDF, R.string.feature_pdf_to_images, "PdfToImages"),
    VIDEO_TO_GIF(FeatureCategory.VIDEO, R.string.feature_video_to_gif, "VideoToGif"),
    DOWNLOAD_TWITTER_IMAGES(FeatureCategory.DOWNLOAD, R.string.feature_download_twitter_images, "DownloadTwitterImages"),
    DOWNLOAD_TWITTER_VIDEO(FeatureCategory.DOWNLOAD, R.string.feature_download_twitter_video, "DownloadTwitterVideo");

    companion object {
        fun fromShareComponent(className: String?): Feature? = when {
            className?.endsWith("CropBlackBorderShare") == true -> CROP_BLACK_BORDER
            className?.endsWith("ImageMergeShare") == true -> IMAGE_MERGE
            className?.endsWith("ImagesToPdfShare") == true -> IMAGES_TO_PDF
            className?.endsWith("PdfToImagesShare") == true -> PDF_TO_IMAGES
            className?.endsWith("VideoToGifShare") == true -> VIDEO_TO_GIF
            className?.endsWith("DownloadTwitterVideoShare") == true -> DOWNLOAD_TWITTER_VIDEO
            className?.endsWith("DownloadTwitterImagesShare") == true -> DOWNLOAD_TWITTER_IMAGES
            className?.endsWith("CopyLocationShare") == true -> COPY_LOCATION
            className?.endsWith("ImageAdjustmentShare") == true -> IMAGE_ADJUSTMENT
            className?.endsWith("ImageSplitShare") == true -> IMAGE_SPLIT
            className?.endsWith("SensitiveRedactionShare") == true -> SENSITIVE_REDACTION
            className?.endsWith("AddWatermarkShare") == true -> ADD_WATERMARK
            else -> null
        }
    }
}
