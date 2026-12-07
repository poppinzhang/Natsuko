package com.poppinzhang.natsuko.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Outline icons for the Add Watermark workflow, matching HomeIcons and SplitIcons; tinted by Icon(). */
internal object WatermarkIcons {
    val Watermark: ImageVector by lazy {
        outline("Watermark") {
            // Image frame, left open at the corner the mark is stamped on
            moveTo(10.2f, 18f); horizontalLineTo(4f); verticalLineTo(4f); horizontalLineTo(18.5f); verticalLineTo(7.8f)
            // Water drop over the bottom-end corner
            moveTo(17f, 10.5f)
            curveTo(17f, 10.5f, 13.4f, 14.3f, 13.4f, 17f)
            arcTo(3.6f, 3.6f, 0f, false, false, 20.6f, 17f)
            curveTo(20.6f, 14.3f, 17f, 10.5f, 17f, 10.5f)
            close()
        }
    }

    val InspectInvisible: ImageVector by lazy {
        outline("InspectInvisibleWatermark") {
            // Magnifier lens and handle
            moveTo(17.5f, 10.5f)
            arcTo(7f, 7f, 0f, true, true, 3.5f, 10.5f)
            arcTo(7f, 7f, 0f, true, true, 17.5f, 10.5f)
            moveTo(15.6f, 15.6f); lineTo(20.5f, 20.5f)
            // The same water drop, found under the lens
            moveTo(10.5f, 6.9f)
            curveTo(10.5f, 6.9f, 8.1f, 9.5f, 8.1f, 11.4f)
            arcTo(2.4f, 2.4f, 0f, false, false, 12.9f, 11.4f)
            curveTo(12.9f, 9.5f, 10.5f, 6.9f, 10.5f, 6.9f)
            close()
        }
    }

    private fun outline(name: String, pathData: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathData,
        ).build()
}
