package com.poppinzhang.natsuko.processing

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import android.graphics.PointF
import android.graphics.Rect
import android.media.FaceDetector
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.ResultPoint
import com.google.zxing.ResultPointCallback
import com.google.zxing.common.DetectorResult
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.common.PerspectiveTransform
import com.google.zxing.multi.qrcode.detector.MultiDetector
import com.google.zxing.qrcode.decoder.Decoder
import com.google.zxing.qrcode.detector.Detector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private const val MAX_VISUAL_EDGE = 1280
private const val MAX_DETAIL_WINDOWS = 9
private const val MAX_FACES = 16
// MultiDetector considers triples of possible finder patterns.
private const val MAX_QR_FINDERS = 48

internal data class VisualDetection(val regions: List<Rect>, val incomplete: Boolean = false)

/** Offline suggestions in the caller's oriented bitmap coordinates, with exclusive right/bottom. */
internal suspend fun detectSensitiveVisuals(bitmap: Bitmap): VisualDetection = withContext(Dispatchers.Default) {
    val chat = detectChatRegions(bitmap)
    val faces = mutableListOf<Rect>()
    val codes = mutableListOf<Rect>()
    // All detail windows have the same dimensions. Reuse the native face detector at each scale.
    val faceDetectors = mutableMapOf<Pair<Int, Int>, FaceDetector>()
    var incomplete = false
    for (window in visualWindows(bitmap.width, bitmap.height)) {
        ensureActive()
        val scale = minOf(1.0, MAX_VISUAL_EDGE.toDouble() / maxOf(window.width(), window.height()))
        // The platform face detector requires even-width RGB_565 input.
        val width = ((window.width() * scale).roundToInt() + 1) and -2
        val height = (window.height() * scale).roundToInt()
        if (minOf(width, height) < 21) continue

        fun collect(boxes: List<VisualBounds>, found: MutableList<Rect>, limit: Int = Int.MAX_VALUE) {
            val xScale = window.width().toDouble() / width
            val yScale = window.height().toDouble() / height
            for (box in boxes) {
                val mapped = Rect(
                    floor(window.left + box.left * xScale).toInt().coerceIn(0, bitmap.width),
                    floor(window.top + box.top * yScale).toInt().coerceIn(0, bitmap.height),
                    ceil(window.left + box.right * xScale).toInt().coerceIn(0, bitmap.width),
                    ceil(window.top + box.bottom * yScale).toInt().coerceIn(0, bitmap.height),
                )
                if (mapped.isEmpty) continue
                val duplicate = found.firstOrNull { sameVisualRegion(it, mapped) }
                if (duplicate != null) duplicate.union(mapped)
                else if (found.size < limit) found.add(mapped)
            }
        }

        val sample = bitmap.visualSample(window, width, height)
        try {
            if (faces.size < MAX_FACES && minOf(width, height) >= 40) {
                val detector = faceDetectors.getOrPut(width to height) { FaceDetector(width, height, MAX_FACES) }
                collect(findFaceBounds(sample, detector), faces, MAX_FACES)
            }
            ensureActive()
            collect(findQrBounds(sample.luminanceSource()), codes)
        } catch (_: QrFinderLimitReached) {
            incomplete = true
        } finally {
            sample.recycle()
        }
    }
    // A face in a message or a thumbnail near the composer still needs its own mask.
    val otherFaces = faces.filterNot { face ->
        chat.composerButtons?.contains(face) == true || chat.masks.any { it.contains(face) }
    }
    VisualDetection(chat.masks + otherFaces + codes, incomplete)
}

private data class ChatRegions(val masks: List<Rect> = emptyList(), val composerButtons: Rect? = null)

private suspend fun detectChatRegions(bitmap: Bitmap): ChatRegions {
    if (bitmap.width < 120 || bitmap.height < bitmap.width) return ChatRegions()
    // Preserve the whole conversation for cross-row evidence, including on scrolling captures.
    val scale = minOf(1.0, 448.0 / bitmap.width, 4096.0 / bitmap.height)
    val width = (bitmap.width * scale).roundToInt()
    if (width < 120) return ChatRegions()
    val height = (bitmap.height * scale).roundToInt()
    val sample = bitmap.visualSample(Rect(0, 0, bitmap.width, bitmap.height), width, height)
    try {
        val context = currentCoroutineContext()
        val layout = findChatLayout(width, height, { y, row ->
            sample.getPixels(row, 0, width, 0, y, width, 1)
        }, context::ensureActive)
        // Cover antialiased edges lost in the sample without extending into the adjacent bubble.
        fun map(box: ChatBox) = Rect(
            floor((box.left - 1) * bitmap.width.toDouble() / width).toInt().coerceAtLeast(0),
            floor((box.top - 1) * bitmap.height.toDouble() / height).toInt().coerceAtLeast(0),
            ceil((box.right + 1) * bitmap.width.toDouble() / width).toInt().coerceAtMost(bitmap.width),
            ceil((box.bottom + 1) * bitmap.height.toDouble() / height).toInt().coerceAtMost(bitmap.height),
        )
        val masks = layout.identities.flatMap { listOfNotNull(map(it.avatar), it.nickname?.let(::map)) }
        // Only the small controls to the right of a confirmed input field resemble the smiley.
        val buttons = layout.composerTop?.let { top ->
            map(ChatBox(width * 3 / 4, top, width, minOf(height, top + width / 5)))
        }
        return ChatRegions(masks, buttons)
    } finally {
        sample.recycle()
    }
}

private fun visualWindows(width: Int, height: Int): List<Rect> = buildList {
    add(Rect(0, 0, width, height))
    val longEdge = maxOf(width, height)
    val shortEdge = minOf(width, height)
    if (longEdge <= MAX_VISUAL_EDGE || longEdge < shortEdge * 2L) return@buildList

    val targetLength = maxOf(shortEdge, MAX_VISUAL_EDGE)
    val overlap = targetLength / 4
    // With the app's 8192 px input limit the nominal stride covers even the longest screenshot.
    val stride = maxOf(targetLength - overlap, ceil((longEdge - overlap).toDouble() / MAX_DETAIL_WINDOWS).toInt())
    val length = stride + overlap
    val lastStart = longEdge - length
    var start = 0
    while (true) {
        add(if (height > width) Rect(0, start, width, start + length) else Rect(start, 0, start + length, height))
        if (start == lastStart) break
        start = minOf(start.toLong() + stride, lastStart.toLong()).toInt()
    }
}

// Compare overlap against the union so a small code near another code retains its own mask.
private fun sameVisualRegion(a: Rect, b: Rect): Boolean {
    val width = minOf(a.right, b.right) - maxOf(a.left, b.left)
    val height = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
    if (width <= 0 || height <= 0) return false
    val intersection = width.toLong() * height
    val union = a.width().toLong() * a.height() + b.width().toLong() * b.height() - intersection
    return intersection >= 0.6 * union
}

private fun Bitmap.visualSample(window: Rect, width: Int, height: Int): Bitmap {
    fun draw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(this, window, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
    }
    // Recording at the analysis size allows hardware input without a full-size GPU readback.
    if (config == Bitmap.Config.HARDWARE) {
        val picture = Picture()
        draw(picture.beginRecording(width, height))
        picture.endRecording()
        return Bitmap.createBitmap(picture, width, height, Bitmap.Config.RGB_565)
    }
    val sample = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
    try {
        draw(Canvas(sample))
        return sample
    } catch (error: Throwable) {
        sample.recycle()
        throw error
    }
}

internal data class VisualBounds(val left: Float, val top: Float, val right: Float, val bottom: Float)

private fun findFaceBounds(sample: Bitmap, detector: FaceDetector): List<VisualBounds> {
    val faces = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
    val count = detector.findFaces(sample, faces)
    val eyes = PointF()
    return buildList {
        for (index in 0 until count) {
            val face = faces[index] ?: continue
            if (face.confidence() < FaceDetector.Face.CONFIDENCE_THRESHOLD) continue
            val span = face.eyesDistance()
            face.getMidPoint(eyes)
            // Include the forehead, temples and chin around the observed eye midpoint.
            add(VisualBounds(
                eyes.x - 1.5f * span, eyes.y - 1.65f * span,
                eyes.x + 1.5f * span, eyes.y + 1.95f * span,
            ))
        }
    }
}

private suspend fun Bitmap.luminanceSource(): LuminanceSource {
    val context = currentCoroutineContext()
    val row = IntArray(width)
    val gray = ByteArray(width * height)
    for (y in 0 until height) {
        context.ensureActive()
        getPixels(row, 0, width, 0, y, width, 1)
        for (x in row.indices) {
            val rgb = row[x]
            gray[y * width + x] = ((Color.red(rgb) + 2 * Color.green(rgb) + Color.blue(rgb)) / 4).toByte()
        }
    }
    return PlanarYUVLuminanceSource(gray, width, height, 0, 0, width, height, false)
}

internal class QrFinderLimitReached : RuntimeException()

internal suspend fun findQrBounds(image: LuminanceSource): List<VisualBounds> {
    val context = currentCoroutineContext()
    context.ensureActive()
    var finders = 0
    val hints = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.NEED_RESULT_POINT_CALLBACK to ResultPointCallback {
            context.ensureActive()
            if (++finders > MAX_QR_FINDERS) throw QrFinderLimitReached()
        },
    )
    return try {
        val matrix = HybridBinarizer(image).blackMatrix
        val decoder = Decoder()
        val candidates = try {
            MultiDetector(matrix).detectMulti(hints)
        } catch (_: ReaderException) {
            emptyArray()
        }
        fun verifiedBounds(candidate: DetectorResult): VisualBounds? {
            context.ensureActive()
            return try {
                // Reject mixed triples from different codes. Only geometry leaves this method.
                decoder.decode(candidate.bits)
                qrBounds(candidate)
            } catch (_: ReaderException) {
                null
            }
        }
        val boxes = candidates.mapNotNull(::verifiedBounds)
        // The multi-code finder enforces tighter shape/size tolerances on perspective views.
        if (boxes.isNotEmpty()) boxes else {
            finders = 0
            listOfNotNull(verifiedBounds(Detector(matrix).detect(hints)))
        }
    } catch (_: ReaderException) {
        emptyList()
    }
}

private fun qrBounds(candidate: DetectorResult): VisualBounds {
    val (bottomLeft, topLeft, topRight) = candidate.points
    val alignment = candidate.points.getOrNull(3)
    val fourth = alignment ?: ResultPoint(
        topRight.x + bottomLeft.x - topLeft.x, topRight.y + bottomLeft.y - topLeft.y,
    )
    val dimension = candidate.bits.width.toFloat()
    // Finder centres are 3.5 modules from the edge. The last alignment centre is 6.5 modules in.
    val farFinder = dimension - 3.5f
    val farControl = if (alignment == null) farFinder else dimension - 6.5f
    val projection = PerspectiveTransform.quadrilateralToQuadrilateral(
        3.5f, 3.5f, farFinder, 3.5f, farControl, farControl, 3.5f, farFinder,
        topLeft.x, topLeft.y, topRight.x, topRight.y, fourth.x, fourth.y, bottomLeft.x, bottomLeft.y,
    )
    // Include the standard four-module quiet zone on all sides, also allowing for sampling error.
    val near = -4f
    val far = dimension + 4f
    val corners = floatArrayOf(near, near, far, near, far, far, near, far)
    projection.transformPoints(corners)
    return VisualBounds(
        minOf(corners[0], corners[2], corners[4], corners[6]),
        minOf(corners[1], corners[3], corners[5], corners[7]),
        maxOf(corners[0], corners[2], corners[4], corners[6]),
        maxOf(corners[1], corners[3], corners[5], corners[7]),
    )
}
