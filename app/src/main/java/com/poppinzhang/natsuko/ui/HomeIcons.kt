package com.poppinzhang.natsuko.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Unified 2dp outline glyphs for the home screen, matching AdjustmentIcons and SplitIcons. */
internal object HomeIcons {
    val ImageMerge: ImageVector by lazy {
        outline("HomeImageMerge") {
            moveTo(4f, 4f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(4f); close()
            moveTo(12f, 4f); verticalLineTo(20f)
            moveTo(12f, 12f); horizontalLineTo(20f)
        }
    }

    val CropBlackBorder: ImageVector by lazy {
        outline("HomeCropBlackBorder") {
            moveTo(4f, 8.5f); verticalLineTo(4f); horizontalLineTo(8.5f)
            moveTo(15.5f, 4f); horizontalLineTo(20f); verticalLineTo(8.5f)
            moveTo(20f, 15.5f); verticalLineTo(20f); horizontalLineTo(15.5f)
            moveTo(8.5f, 20f); horizontalLineTo(4f); verticalLineTo(15.5f)
            moveTo(8.5f, 8.5f); horizontalLineTo(15.5f); verticalLineTo(15.5f); horizontalLineTo(8.5f); close()
        }
    }

    val SensitiveRedaction: ImageVector by lazy {
        outline("HomeSensitiveRedaction") {
            moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
            moveTo(9.9f, 5.2f)
            curveTo(10.6f, 5.05f, 11.3f, 5f, 12f, 5f)
            curveTo(16.5f, 5f, 20.1f, 8.2f, 21.5f, 12f)
            curveTo(20.9f, 13.6f, 19.9f, 15.1f, 18.6f, 16.2f)
            moveTo(14.1f, 18.8f)
            curveTo(13.4f, 18.95f, 12.7f, 19f, 12f, 19f)
            curveTo(7.5f, 19f, 3.9f, 15.8f, 2.5f, 12f)
            curveTo(3.2f, 10.1f, 4.4f, 8.4f, 6.0f, 7.2f)
            moveTo(10.2f, 10.2f)
            arcTo(2.6f, 2.6f, 0f, false, false, 13.8f, 13.8f)
        }
    }

    val CopyLocation: ImageVector by lazy {
        outline("HomeCopyLocation") {
            moveTo(12f, 21f)
            curveTo(12f, 21f, 5.5f, 15.2f, 5.5f, 9.8f)
            arcTo(6.5f, 6.5f, 0f, true, true, 18.5f, 9.8f)
            curveTo(18.5f, 15.2f, 12f, 21f, 12f, 21f)
            close()
            moveTo(14.2f, 9.8f)
            arcTo(2.2f, 2.2f, 0f, true, true, 9.8f, 9.8f)
            arcTo(2.2f, 2.2f, 0f, true, true, 14.2f, 9.8f)
        }
    }

    val ImagesToPdf: ImageVector by lazy {
        outline("HomeImagesToPdf") {
            moveTo(5.5f, 3f); horizontalLineTo(14f); lineTo(18.5f, 7.5f); verticalLineTo(21f); horizontalLineTo(5.5f); close()
            moveTo(14f, 3f); verticalLineTo(7.5f); horizontalLineTo(18.5f)
            moveTo(8f, 17.5f); lineTo(10.8f, 14f); lineTo(13f, 16.2f); lineTo(14.6f, 14.6f); lineTo(16f, 17.5f)
            moveTo(10.4f, 10.8f)
            arcTo(0.8f, 0.8f, 0f, true, true, 8.8f, 10.8f)
            arcTo(0.8f, 0.8f, 0f, true, true, 10.4f, 10.8f)
        }
    }

    val PdfToImages: ImageVector by lazy {
        outline("HomePdfToImages") {
            moveTo(4.5f, 15.5f); verticalLineTo(4f); horizontalLineTo(14.5f)
            moveTo(8f, 8f); horizontalLineTo(20f); verticalLineTo(20f); horizontalLineTo(8f); close()
            moveTo(10.5f, 17.2f); lineTo(13.2f, 13.8f); lineTo(15.2f, 16f); lineTo(16.7f, 14.4f); lineTo(18.2f, 17.2f)
        }
    }

    val VideoToGif: ImageVector by lazy {
        outline("HomeVideoToGif") {
            moveTo(3.5f, 5f); horizontalLineTo(20.5f); verticalLineTo(19f); horizontalLineTo(3.5f); close()
            moveTo(7f, 5f); verticalLineTo(19f)
            moveTo(17f, 5f); verticalLineTo(19f)
            moveTo(3.5f, 9.5f); horizontalLineTo(7f)
            moveTo(3.5f, 14.5f); horizontalLineTo(7f)
            moveTo(17f, 9.5f); horizontalLineTo(20.5f)
            moveTo(17f, 14.5f); horizontalLineTo(20.5f)
            moveTo(10.5f, 9.5f); lineTo(14.5f, 12f); lineTo(10.5f, 14.5f); close()
        }
    }

    val DownloadVideo: ImageVector by lazy {
        outline("HomeDownloadVideo") {
            moveTo(4f, 4f); horizontalLineTo(20f); verticalLineTo(13.5f); horizontalLineTo(4f); close()
            moveTo(10.5f, 6.8f); lineTo(14.3f, 8.75f); lineTo(10.5f, 10.7f); close()
            moveTo(12f, 13.5f); verticalLineTo(20.5f)
            moveTo(9f, 17.8f); lineTo(12f, 20.5f); lineTo(15f, 17.8f)
        }
    }

    val DownloadImages: ImageVector by lazy {
        outline("HomeDownloadImages") {
            moveTo(4f, 4f); horizontalLineTo(20f); verticalLineTo(13.5f); horizontalLineTo(4f); close()
            moveTo(6.8f, 11.8f); lineTo(10f, 8.3f); lineTo(12.6f, 10.8f); lineTo(14.8f, 8.8f); lineTo(17.2f, 11.8f)
            moveTo(12f, 13.5f); verticalLineTo(20.5f)
            moveTo(9f, 17.8f); lineTo(12f, 20.5f); lineTo(15f, 17.8f)
        }
    }

    val Settings: ImageVector by lazy {
        outline("HomeSettings") {
            moveTo(4f, 7f); horizontalLineTo(8f)
            moveTo(12f, 7f); horizontalLineTo(20f)
            moveTo(12f, 7f); arcTo(2f, 2f, 0f, true, true, 8f, 7f); arcTo(2f, 2f, 0f, true, true, 12f, 7f)
            moveTo(4f, 12f); horizontalLineTo(13f)
            moveTo(17f, 12f); horizontalLineTo(20f)
            moveTo(17f, 12f); arcTo(2f, 2f, 0f, true, true, 13f, 12f); arcTo(2f, 2f, 0f, true, true, 17f, 12f)
            moveTo(4f, 17f); horizontalLineTo(9f)
            moveTo(13f, 17f); horizontalLineTo(20f)
            moveTo(13f, 17f); arcTo(2f, 2f, 0f, true, true, 9f, 17f); arcTo(2f, 2f, 0f, true, true, 13f, 17f)
        }
    }

    val Info: ImageVector by lazy {
        outline("HomeInfo") {
            moveTo(20.5f, 12f)
            arcTo(8.5f, 8.5f, 0f, true, true, 3.5f, 12f)
            arcTo(8.5f, 8.5f, 0f, true, true, 20.5f, 12f)
            moveTo(12f, 11.2f); verticalLineTo(16f)
            moveTo(12f, 8f); verticalLineTo(8.1f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        outline("HomeChevronRight", autoMirror = true) {
            moveTo(9.5f, 6.5f); lineTo(15f, 12f); lineTo(9.5f, 17.5f)
        }
    }

    val Check: ImageVector by lazy {
        outline("HomeCheck") {
            moveTo(5.5f, 12.5f); lineTo(10f, 17f); lineTo(18.5f, 7.5f)
        }
    }

    private fun outline(
        name: String,
        autoMirror: Boolean = false,
        pathData: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    ).path(
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = pathData,
    ).build()
}
