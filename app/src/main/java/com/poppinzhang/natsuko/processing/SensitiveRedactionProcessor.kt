package com.poppinzhang.natsuko.processing

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import com.poppinzhang.natsuko.R
import com.poppinzhang.natsuko.data.OutputRepository
import com.poppinzhang.natsuko.model.Feature
import com.poppinzhang.natsuko.model.LocalizedIOException
import com.poppinzhang.natsuko.model.OutputArtifact
import com.poppinzhang.natsuko.model.checkText
import com.poppinzhang.natsuko.model.requireText
import com.poppinzhang.natsuko.model.text
import java.io.File
import java.io.FileNotFoundException
import java.io.FilterOutputStream
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine

internal class SensitiveRedactionProcessor(
    private val context: Context,
    private val outputs: OutputRepository,
) {
    suspend fun load(uri: Uri): Bitmap {
        val work = currentCoroutineContext()
        // One provider read, including for pipes. Unlink before writing any source bytes so
        // cancellation or process death cannot leave an unredacted working file in the cache.
        val temp = File.createTempFile("redaction-", ".tmp", context.cacheDir)
        try {
            return RandomAccessFile(temp, "rw").use { snapshot ->
                checkText(temp.delete()) { text(R.string.backend_file_open_failed) }
                copySource(uri, snapshot)
                rejectImageSequences(snapshot) { work.ensureActive() }
                val source = ImageDecoder.createSource {
                    snapshot.seek(0)
                    AssetFileDescriptor(ParcelFileDescriptor.dup(snapshot.fd), 0, snapshot.length())
                }
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    work.ensureActive()
                    requireText(!info.isAnimated) { text(R.string.redaction_animated) }
                    val size = info.size
                    requireText(size.width <= 8192 && size.height <= 8192 &&
                        size.width.toLong() * size.height <= 16_000_000L) { text(R.string.redaction_pixel_limit) }
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                }
                if (decoded.hasGainmap()) decoded.gainmap = null
                decoded.density = Bitmap.DENSITY_NONE
                // Normalize high-bit-depth sources once so the preview and the 8-bit PNG use
                // the same pixels, including at the edge of each mask.
                if (decoded.config == Bitmap.Config.ARGB_8888) return@use decoded
                try {
                    decoded.copy(Bitmap.Config.ARGB_8888, false)
                        ?: throw LocalizedIOException(text(R.string.redaction_memory_limit))
                } finally {
                    decoded.recycle()
                }
            }
        } catch (error: FileNotFoundException) {
            throw LocalizedIOException(text(R.string.backend_file_open_failed), error)
        } catch (error: SecurityException) {
            throw LocalizedIOException(text(R.string.backend_file_open_failed), error)
        } finally {
            temp.delete()
        }
    }

    /** Cancel provider acquisition and close a slow pipe even while its worker is blocked in read(). */
    private suspend fun copySource(uri: Uri, snapshot: RandomAccessFile): Unit = suspendCancellableCoroutine { read ->
        val signal = CancellationSignal()
        val opened = AtomicReference<AssetFileDescriptor?>()
        read.invokeOnCancellation {
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                runCatching { signal.cancel() }
                runCatching { opened.get()?.close() }
            }
        }
        try {
            val descriptor = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                ?: throw LocalizedIOException(text(R.string.backend_file_open_failed))
            descriptor.use {
                opened.set(it)
                it.createInputStream().use { input ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        read.context.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        requireText(snapshot.filePointer + count <= MAX_ENCODED_BYTES) { text(R.string.redaction_input_size_limit) }
                        snapshot.write(buffer, 0, count)
                    }
                }
            }
            read.resume(Unit)
        } catch (error: Exception) {
            read.resumeWithException(error)
        } finally {
            opened.set(null)
        }
    }

    // Some platform decoders expose only the default still image of APNG or a HEIF/AVIF
    // sequence. Check their container declarations before relying on ImageInfo.isAnimated.
    private fun rejectImageSequences(file: RandomAccessFile, checkpoint: () -> Unit) {
        file.seek(0)
        val length = file.length()
        if (length < 8) return
        val prefix = file.readLong()
        if (prefix == PNG_SIGNATURE) {
            while (file.filePointer + 12 <= length) {
                checkpoint()
                val size = file.readInt().toLong() and 0xffffffffL
                val type = file.readInt()
                requireText(type != PNG_ANIMATION_CONTROL) { text(R.string.redaction_animated) }
                if (type == PNG_IMAGE_DATA) return // APNG requires acTL before the first IDAT.
                val next = file.filePointer + size + 4
                requireText(next <= length) { text(R.string.backend_image_invalid) }
                file.seek(next)
            }
        } else if (prefix.toInt() == ISO_FILE_TYPE) {
            val size32 = prefix ushr 32
            val boxEnd = when (size32) {
                0L -> length
                1L -> file.readLong()
                else -> size32
            }
            requireText(boxEnd in file.filePointer + 8..length) { text(R.string.backend_image_invalid) }
            val primaryBrand = file.readInt()
            file.readInt() // minor version
            requireText(primaryBrand !in SEQUENCE_BRANDS) { text(R.string.redaction_animated) }
            while (file.filePointer + 4 <= boxEnd) {
                checkpoint()
                requireText(file.readInt() !in SEQUENCE_BRANDS) { text(R.string.redaction_animated) }
            }
        }
    }

    fun export(
        bitmap: Bitmap,
        regions: List<Rect>,
        style: RedactionStyleRenderer = RedactionStyleRegistry.defaultStyle,
        checkpoint: () -> Unit,
    ): OutputArtifact {
        checkpoint()
        val masks = regions.mapNotNull { clamp(it, bitmap) }
        requireText(masks.isNotEmpty()) { text(R.string.redaction_mask_required) }
        val result = bitmap.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw LocalizedIOException(text(R.string.redaction_memory_limit))
        try {
            val canvas = Canvas(result)
            masks.forEach { mask ->
                checkpoint()
                val saved = canvas.save()
                try {
                    canvas.clipRect(mask)
                    style.renderMask(canvas, RectF(mask), bitmap, mask)
                } finally {
                    canvas.restoreToCount(saved)
                }
            }
            val directory = outputs.createRunDirectory(Feature.SENSITIVE_REDACTION)
            val output = File(directory, "redacted-${UUID.randomUUID()}.png")
            val partial = File(directory, "${output.name}.part")
            try {
                partial.outputStream().use { stream ->
                    val checked = object : FilterOutputStream(stream) {
                        override fun write(buffer: ByteArray, offset: Int, length: Int) {
                            checkpoint()
                            out.write(buffer, offset, length)
                        }
                        override fun write(value: Int) {
                            checkpoint()
                            out.write(value)
                        }
                    }
                    val encoded = result.compress(Bitmap.CompressFormat.PNG, 100, checked)
                    // The native encoder can translate a stream exception into a false result.
                    checkpoint()
                    checkText(encoded) { text(R.string.backend_write_image_failed) }
                }
                checkpoint()
                checkText(partial.renameTo(output)) { text(R.string.backend_write_image_failed) }
                return OutputArtifact(output, "image/png", text(R.string.feature_sensitive_redaction))
            } finally {
                partial.delete()
                directory.delete() // only succeeds for an empty, abandoned run
            }
        } finally {
            result.recycle()
        }
    }

    companion object {
        private const val MAX_ENCODED_BYTES = 96L * 1024 * 1024
        private val PNG_SIGNATURE = 0x89504e470d0a1a0aUL.toLong()
        private const val PNG_ANIMATION_CONTROL = 0x6163544c // acTL
        private const val PNG_IMAGE_DATA = 0x49444154 // IDAT
        private const val ISO_FILE_TYPE = 0x66747970 // ftyp
        private val SEQUENCE_BRANDS = setOf(0x6d736631, 0x61766973, 0x68657663, 0x68657678) // msf1, avis, hevc, hevx

        fun clamp(region: Rect, bitmap: Bitmap): Rect? =
            Rect(region).takeIf { it.intersect(0, 0, bitmap.width, bitmap.height) && !it.isEmpty }
    }
}
