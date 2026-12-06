package com.poppinzhang.natsuko.processing

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.googlecode.tesseract.android.ResultIterator
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_SYMBOL
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_WORD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class SensitiveInfoDetector(context: Context) {
    private val app = context.applicationContext

    /** The caller owns the already oriented bitmap. Only source-pixel boxes leave this method. */
    suspend fun detect(bitmap: Bitmap): List<Rect> = withContext(Dispatchers.Default) {
        // Bound native memory across concurrent requests and protect first-use model installation.
        engineLock.withLock {
            val job = currentCoroutineContext().job
            val models = withContext(Dispatchers.IO) { installModels(job) }
            lateinit var engine: TessBaseAPI
            // This callback and stop() run on the recognition thread. The iterator and engine
            // are always released there, after the native call has returned.
            engine = TessBaseAPI { if (!job.isActive) engine.stop() }
            try {
                check(engine.init(models.path, "eng+chi_sim", TessBaseAPI.OEM_LSTM_ONLY)) {
                    "Could not initialize bundled OCR models"
                }
                engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
                engine.setVariable("debug_file", "/dev/null")
                // The app imports software bitmaps. Other callers may supply a hardware bitmap,
                // which Canvas must read back once before software strip rendering.
                val readable = if (bitmap.config == Bitmap.Config.HARDWARE) {
                    checkNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
                } else bitmap
                try {
                    scan(readable, engine, job)
                } finally {
                    if (readable !== bitmap) readable.recycle()
                }
            } finally {
                engine.recycle()
            }
        }
    }

    private fun installModels(job: Job): File {
        val root = File(app.noBackupFilesDir, "ocr/tessdata_fast-4.1.0")
        val directory = File(root, "tessdata")
        directory.mkdirs()
        check(directory.isDirectory) { "Could not create OCR model directory" }
        for ((name, size) in modelSizes) {
            job.ensureActive()
            val file = File(directory, name)
            if (file.length() == size) continue
            val temp = File.createTempFile("model-", ".tmp", directory)
            try {
                app.assets.open("ocr/$name").use { source ->
                    temp.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            job.ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                        }
                    }
                }
                check(temp.length() == size) { "Incomplete bundled OCR model" }
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                temp.delete()
            }
        }
        return root
    }

    private fun scan(bitmap: Bitmap, engine: TessBaseAPI, job: Job): List<Rect> {
        val width = minOf(bitmap.width, MAX_TILE_WIDTH)
        val scale = width.toDouble() / bitmap.width
        val stripHeight = (MAX_TILE_HEIGHT / scale).roundToInt()
        val overlap = (TILE_OVERLAP / scale).roundToInt()
        val found = mutableListOf<Rect>()
        var top = 0
        while (top < bitmap.height) {
            job.ensureActive()
            val bottom = minOf(bitmap.height.toLong(), top.toLong() + stripHeight).toInt()
            val source = Rect(0, top, bitmap.width, bottom)
            val height = (source.height() * scale).roundToInt().coerceAtLeast(1)
            val tile = renderTile(bitmap, source, width, height)
            try {
                engine.setImage(tile)
                job.ensureActive()
                check(engine.getHOCRText(0) != null) { "OCR did not complete" }
                job.ensureActive()
                val fields = mutableListOf<ContactField>()
                val iterator = engine.resultIterator
                val boxes = if (iterator == null) mutableListOf() else try {
                    matchedBoxes(iterator, fields, job)
                } finally {
                    iterator.delete()
                }
                for (field in fields) {
                    job.ensureActive()
                    val ink = field.valueInk(tile) ?: continue
                    if (boxes.any { it.contains(ink) }) continue
                    if (recognizeContactField(engine, field, ink, width, height, job)) boxes.add(ink)
                }
                for (box in boxes) {
                    val mapped = mapToSource(box, source, width, height, bitmap.height)
                    // Overlapping strips and the focused pass can see the same value twice.
                    val previous = found.findLast { similarBox(it, mapped) }
                    if (previous == null) found.add(mapped) else previous.union(mapped)
                }
            } finally {
                if (tile !== bitmap) tile.recycle()
            }
            engine.clear()
            if (bottom == bitmap.height) break
            top = bottom - overlap
        }
        return found
    }

    private fun renderTile(bitmap: Bitmap, source: Rect, width: Int, height: Int): Bitmap {
        if (source.height() == bitmap.height && width == bitmap.width && !bitmap.hasAlpha() &&
            bitmap.config == Bitmap.Config.ARGB_8888) return bitmap

        val tile = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        tile.eraseColor(Color.WHITE)
        Canvas(tile).drawBitmap(bitmap, source, Rect(0, 0, width, height), Paint(Paint.FILTER_BITMAP_FLAG))
        return tile
    }

    private fun recognizeContactField(
        engine: TessBaseAPI, field: ContactField, ink: Rect, width: Int, height: Int, job: Job,
    ): Boolean {
        // Asterisks and the last few digits are readily confused with letters or dropped in a
        // sparse block. Retry only this isolated cell, with enough margin to recognize its edges.
        val pad = maxOf(2, ink.height() / 4)
        val area = Rect(ink).apply {
            inset(-pad, -pad)
            intersect(0, 0, width, height)
        }
        engine.setRectangle(area)
        engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_SINGLE_LINE
        if (field.phone) engine.setVariable("tessedit_char_whitelist", "0123456789+*-×Xx•●·∙﹡✱✳")
        return try {
            if (engine.getHOCRText(0) == null) return false
            job.ensureActive()
            SensitiveTextMatcher.isContactField(engine.getUTF8Text().orEmpty(), field.phone)
        } finally {
            if (field.phone) engine.setVariable("tessedit_char_whitelist", "")
            engine.pageSegMode = TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT
        }
    }

    private fun matchedBoxes(iterator: ResultIterator, fields: MutableList<ContactField>, job: Job): MutableList<Rect> {
        val result = mutableListOf<Rect>()
        val line = StringBuilder()
        val boxes = mutableListOf<Rect?>()
        fun finishLine() {
            val text = line.toString()
            ContactField.fromLine(text, boxes)?.let(fields::add)
            for (range in SensitiveTextMatcher.ranges(text)) {
                val box = Rect()
                for (i in range) boxes[i]?.let { box.union(it) }
                if (!box.isEmpty) result.add(box)
            }
            line.clear()
            boxes.clear()
        }
        iterator.begin()
        do {
            job.ensureActive()
            if (iterator.isAtBeginningOf(RIL_TEXTLINE) && line.isNotEmpty()) finishLine()
            val symbol = iterator.getUTF8Text(RIL_SYMBOL)
            if (symbol.isNullOrEmpty()) continue
            val rect = iterator.getBoundingRect(RIL_SYMBOL)
            if (rect.isEmpty) continue
            val previous = boxes.lastOrNull()
            if (previous != null && iterator.isAtBeginningOf(RIL_WORD)) {
                val gap = rect.left - previous.right
                val glyphHeight = maxOf(previous.height(), rect.height())
                // Tesseract sometimes splits punctuation or a digit string into multiple words.
                // Preserve visible word spacing. A wide column gutter terminates the line.
                if (gap > glyphHeight * 2) finishLine()
                else if (gap > glyphHeight * 0.18) {
                    line.append(' ')
                    boxes.add(null)
                }
            }
            line.append(symbol)
            repeat(symbol.length) { boxes.add(rect) }
        } while (iterator.next(RIL_SYMBOL))
        finishLine()
        return result
    }

    private fun mapToSource(box: Rect, strip: Rect, width: Int, height: Int, sourceHeight: Int): Rect {
        val xScale = strip.width().toDouble() / width
        val yScale = strip.height().toDouble() / height
        val pad = maxOf(2, ceil(box.height() * 0.12).toInt())
        return Rect(
            floor((box.left - pad) * xScale).toInt().coerceIn(0, strip.width()),
            (strip.top + floor((box.top - pad) * yScale).toInt()).coerceIn(0, sourceHeight),
            ceil((box.right + pad) * xScale).toInt().coerceIn(0, strip.width()),
            (strip.top + ceil((box.bottom + pad) * yScale).toInt()).coerceIn(0, sourceHeight),
        )
    }

    private fun similarBox(first: Rect, second: Rect): Boolean {
        val w = minOf(first.right, second.right) - maxOf(first.left, second.left)
        val h = minOf(first.bottom, second.bottom) - maxOf(first.top, second.top)
        if (w <= 0 || h <= 0) return false
        val smaller = minOf(first.width().toLong() * first.height(), second.width().toLong() * second.height())
        return w.toLong() * h >= smaller * 0.80
    }

    private companion object {
        val engineLock = Mutex()
        val modelSizes = mapOf("eng.traineddata" to 4_113_088L, "chi_sim.traineddata" to 2_469_156L)
        const val MAX_TILE_WIDTH = 2400
        const val MAX_TILE_HEIGHT = 1440
        const val TILE_OVERLAP = 160
    }
}
