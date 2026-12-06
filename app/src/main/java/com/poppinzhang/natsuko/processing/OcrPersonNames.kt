package com.poppinzhang.natsuko.processing

import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

internal typealias PersonRangeFinder = (String) -> List<IntRange>

/** One image's inference budget and failure state. OCR text is never cached. */
internal class OcrPersonNames(private val job: Job, private val load: () -> PersonRangeFinder) {
    private var finder: PersonRangeFinder? = null
    private var remaining = MAX_IMAGE_LENGTH
    var incomplete = false
        private set

    fun ranges(line: String): List<IntRange> {
        if (line.codePoints().noneMatch { Character.UnicodeScript.of(it) == Character.UnicodeScript.HAN }) return emptyList()
        // The model takes a complete cell to preserve context and original UTF-16 offsets.
        if (line.length > LacPersonModel.MAX_LINE_LENGTH || line.length > remaining) {
            incomplete = true
            return emptyList()
        }
        remaining -= line.length
        job.ensureActive()
        val ranges = tryDetection {
            val recognize = finder ?: load().also { finder = it }
            job.ensureActive()
            recognize(line).also { spans ->
                check(spans.all { !it.isEmpty() && it.first >= 0 && it.last < line.length })
            }
        }
        job.ensureActive()
        if (ranges != null) return ranges
        // Continue the structured rules for this image, including later OCR strips.
        incomplete = true
        remaining = 0
        return emptyList()
    }

    private companion object {
        const val MAX_IMAGE_LENGTH = 4096 // UTF-16 units submitted across all eligible OCR cells.
    }
}
