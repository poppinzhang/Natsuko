package com.poppinzhang.natsuko.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import android.system.ErrnoException
import android.system.OsConstants
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.InputItem
import com.poppinzhang.natsuko.model.InvisibleWatermarkExtractionResult
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import com.poppinzhang.natsuko.model.LocalizedFailure
import com.poppinzhang.natsuko.model.LocalizedIOException
import com.poppinzhang.natsuko.model.LocalizedIllegalStateException
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.ProcessingFailure
import com.poppinzhang.natsuko.model.ProcessingOutcome
import com.poppinzhang.natsuko.model.UiText
import com.poppinzhang.natsuko.model.WatermarkOptions
import com.poppinzhang.natsuko.model.WatermarkType
import com.poppinzhang.natsuko.model.checkText
import com.poppinzhang.natsuko.model.requireText
import com.poppinzhang.natsuko.model.text
import com.poppinzhang.natsuko.model.userMessage
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlin.math.roundToInt

/** A display-sized decode for the configuration preview and the oriented size the export draws on. */
class WatermarkPreview(val bitmap: Bitmap, val sourceSize: ImageSize)

class WatermarkProcessor(
    private val context: Context,
    private val outputRepository: OutputRepository,
) {
    /** Writes one lossless PNG per input; a failed image is reported without stopping the batch. */
    fun process(
        inputs: List<InputItem>,
        options: WatermarkOptions,
        onProgress: (Int, Int, UiText) -> Unit,
    ): ProcessingOutcome {
        requireText(inputs.isNotEmpty()) { text(R.string.backend_select_image) }
        val watermarkText = options.trimmedText
        requireText(watermarkText.isNotEmpty()) { text(R.string.backend_watermark_empty_text) }
        when (options.type) {
            WatermarkType.VISIBLE -> requireText(watermarkText.length <= WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH) {
                text(R.string.backend_watermark_visible_text_too_long, WatermarkOptions.MAX_VISIBLE_TEXT_LENGTH)
            }
            WatermarkType.INVISIBLE -> requireText(options.invisibleByteCount() in 1..WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES) {
                text(R.string.backend_watermark_invisible_text_too_long, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES)
            }
        }
        val directory = outputRepository.createRunDirectory(Feature.ADD_WATERMARK)
        val outputs = mutableListOf<OutputArtifact>()
        val failures = mutableListOf<ProcessingFailure>()
        val doneDetail = text(
            if (options.type == WatermarkType.VISIBLE) R.string.backend_watermark_visible_done else R.string.backend_watermark_invisible_done,
        )

        var finished = false
        try {
            inputs.forEachIndexed { index, input ->
                val output = directory.resolve("${index + 1}_${outputStem(input.displayName)}_watermarked.png")
                var bitmap: Bitmap? = null
                var saved = false

                // The caller's progress callback also checks its coroutine context, so cancellation is
                // observed while decoding, embedding, and on every PNG stream write.
                fun checkpoint(message: UiText = text(R.string.backend_watermark_applying, input.displayName)) {
                    if (Thread.currentThread().isInterrupted) throw CancellationException("Processing cancelled")
                    onProgress(index, inputs.size, message)
                }

                try {
                    checkpoint()
                    val decoded = decode(input.uri, mutable = true).also { bitmap = it }
                    checkpoint()
                    val target = when (options.type) {
                        WatermarkType.VISIBLE -> decoded.also {
                            VisibleWatermarkRenderer.drawVisibleWatermark(Canvas(it), it.width, it.height, watermarkText, options.visible)
                        }
                        WatermarkType.INVISIBLE -> toArgb8888(decoded).also {
                            bitmap = it
                            embedInvisible(it, watermarkText, options.invisible.strength) { checkpoint() }
                        }
                    }
                    val savingMessage = text(R.string.backend_watermark_saving, input.displayName)
                    checkpoint(savingMessage)
                    writePng(target, output) { checkpoint(savingMessage) }
                    checkpoint(text(R.string.backend_saved_image, input.displayName))
                    outputs += OutputArtifact(output, "image/png", UiText.Literal(input.displayName), detail = doneDetail)
                    saved = true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    failures += ProcessingFailure(input.displayName, error.userMessage(R.string.backend_image_invalid))
                } catch (_: OutOfMemoryError) {
                    failures += ProcessingFailure(input.displayName, text(R.string.backend_watermark_image_too_large))
                } finally {
                    if (!saved) output.delete()
                    bitmap?.takeUnless { it.isRecycled }?.recycle()
                }
                onProgress(index + 1, inputs.size, text(R.string.backend_images_processed, index + 1, inputs.size))
            }
            // Keep per-file diagnostics even when every input fails.
            return ProcessingOutcome(outputs, failures).also { finished = true }
        } finally {
            // Only a returned outcome can be reviewed. Remove this run's files if cancelled.
            if (!finished) outputs.forEach { it.file.delete() }
            if (!finished || outputs.isEmpty()) directory.delete()
        }
    }

    /**
     * Decodes [uri] for the live preview with its longer edge reduced to [maxEdge]. The source size is
     * reported as well: the visible watermark has a minimum text size in pixels, so the preview must
     * lay it out on the real dimensions to match the export.
     */
    fun decodePreview(uri: Uri, maxEdge: Int = PREVIEW_MAX_EDGE): WatermarkPreview {
        var sourceSize: ImageSize? = null
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            // The export rejects animated images, so a first-frame preview would promise a result it cannot give.
            checkText(!info.isAnimated) { text(R.string.backend_watermark_animated) }
            // ImageDecoder reports the oriented dimensions and applies the same orientation to the pixels.
            val size = ImageSize(info.size.width, info.size.height).also { sourceSize = it }
            val largest = maxOf(size.width, size.height)
            if (largest > maxEdge) {
                val scale = maxEdge.toFloat() / largest
                decoder.setTargetSize(
                    (size.width * scale).roundToInt().coerceAtLeast(1),
                    (size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            // Full colour: LOW_RAM would band the gradients that the watermark is judged against.
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        }
        return WatermarkPreview(bitmap, checkNotNull(sourceSize) { "Image header was not decoded" })
    }

    /** Reads a Natsuko invisible watermark from [uri] without writing anything. */
    fun extractInvisibleWatermark(uri: Uri, checkpoint: () -> Unit = {}): InvisibleWatermarkExtractionResult {
        val bitmap = try {
            decode(uri, mutable = false)
        } catch (error: Exception) {
            throw when (error) {
                is LocalizedFailure -> error
                is CancellationException -> error
                else -> LocalizedIllegalStateException(text(R.string.backend_watermark_inspect_failed), error)
            }
        } catch (_: OutOfMemoryError) {
            throw LocalizedIllegalStateException(text(R.string.backend_watermark_image_too_large))
        }
        try {
            checkpoint()
            val width = bitmap.width
            val height = bitmap.height
            // getPixels converts any decoded config to the same unpremultiplied 8-bit ARGB used while embedding.
            val pixels = IntArray(width * height)
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            return InvisibleWatermarkCodec.extract(pixels, width, height, checkpoint)
        } catch (_: OutOfMemoryError) {
            throw LocalizedIllegalStateException(text(R.string.backend_watermark_image_too_large))
        } finally {
            bitmap.recycle()
        }
    }

    private fun embedInvisible(
        bitmap: Bitmap,
        watermarkText: String,
        strength: InvisibleWatermarkStrength,
        checkpoint: () -> Unit,
    ) {
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        try {
            InvisibleWatermarkCodec.embed(pixels, width, height, watermarkText, strength, checkpoint)
        } catch (small: InvisibleWatermarkCodec.ImageTooSmallException) {
            throw LocalizedIllegalStateException(
                text(R.string.backend_watermark_image_too_small, small.minWidth, small.minHeight),
                small,
            )
        } catch (transparent: InvisibleWatermarkCodec.InsufficientOpaqueAreaException) {
            throw LocalizedIllegalStateException(
                text(R.string.backend_watermark_insufficient_opaque_area),
                transparent,
            )
        } catch (unreadable: InvisibleWatermarkCodec.UnembeddableImageException) {
            throw LocalizedIllegalStateException(
                text(R.string.backend_watermark_invisible_unreadable),
                unreadable,
            )
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    /**
     * Wide-gamut or 16-bit sources may decode as RGBA_F16. The invisible watermark is defined on 8-bit
     * values, so it is embedded into an ARGB_8888 copy that the PNG stores exactly.
     */
    private fun toArgb8888(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        val copy = checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, true)) { "Unable to convert the image to ARGB_8888" }
        bitmap.recycle()
        return copy
    }

    private fun writePng(bitmap: Bitmap, file: File, checkpoint: () -> Unit) {
        var writeFailure: IOException? = null
        val success = file.outputStream().use { stream ->
            val checked = object : FilterOutputStream(stream) {
                override fun write(buffer: ByteArray, offset: Int, length: Int) {
                    checkpoint()
                    try {
                        out.write(buffer, offset, length)
                    } catch (error: IOException) {
                        writeFailure = error
                        throw error
                    }
                }

                override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
            }
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, checked)
        }
        checkpoint()
        writeFailure?.let { error ->
            val full = generateSequence<Throwable>(error) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
            throw LocalizedIOException(text(if (full) R.string.backend_storage_full else R.string.backend_write_image_failed), error)
        }
        checkText(success) { text(R.string.backend_write_image_failed) }
    }

    private fun decode(uri: Uri, mutable: Boolean): Bitmap {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            checkText(!info.isAnimated) { text(R.string.backend_watermark_animated) }
            // Full resolution is kept so the export matches the source pixel for pixel. An ARGB_8888 bitmap
            // and pixel buffer need ~128 MB (briefly ~192 MB while converting RGBA_F16); larger images fail individually.
            checkText(info.size.width <= MAX_EDGE && info.size.height <= MAX_EDGE &&
                info.size.width.toLong() * info.size.height <= MAX_PIXELS) {
                text(R.string.backend_watermark_image_too_large)
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.memorySizePolicy = ImageDecoder.MEMORY_POLICY_DEFAULT
            decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            // Drawing and setPixels happen in place, so no second full-size copy is allocated.
            decoder.isMutableRequired = mutable
            // ImageDecoder applies EXIF orientation and rejects corrupt input by default.
        }
        // PNG output has no gain map; dropping it keeps the edited base image as the single source of truth.
        if (mutable && bitmap.hasGainmap()) bitmap.gainmap = null
        return bitmap
    }

    private fun outputStem(displayName: String): String {
        // At most 210 UTF-8 bytes leaves room under the 255-byte filename limit
        // for any Int batch index and "_watermarked.png". Do not split surrogate pairs.
        val stem = OutputRepository.safeStem(displayName).take(70)
        return if (stem.last().isHighSurrogate()) stem.dropLast(1) else stem
    }

    companion object {
        /** Longer edge of the configuration preview: sharp on a phone, small enough to switch quickly. */
        const val PREVIEW_MAX_EDGE = 1024
        private const val MAX_EDGE = 8192
        private const val MAX_PIXELS = 16_000_000L
    }
}
