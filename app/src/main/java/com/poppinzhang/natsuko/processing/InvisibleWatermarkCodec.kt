package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.model.InvisibleWatermarkExtractionResult
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import com.poppinzhang.natsuko.model.WatermarkOptions
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Blind text watermark carried by the sign of one mid-frequency luminance pattern in each 8×8 block.
 *
 * The pattern is the orthonormal difference of the (2, 3) and (3, 2) DCT basis functions. Every
 * channel of a pixel receives the same delta, so only BT.601 luminance changes and the 8×8 grid
 * stays aligned with JPEG's. A frame of magic, version, length, zero-padded UTF-8 payload, and
 * CRC-16 is Hamming(7,4) coded, scrambled, and spread over all blocks by a coprime permutation;
 * extraction sums clipped per-block projections and soft-decodes each codeword.
 *
 * Blocks containing any pixel with alpha below 250 are never modified or read. The block grid
 * starts at the top-left corner, so extraction requires the original dimensions (or an image
 * cropped only from the bottom); scaling, rotation, or left/top cropping break alignment.
 */
object InvisibleWatermarkCodec {
    class ImageTooSmallException(val minWidth: Int, val minHeight: Int) : IllegalArgumentException(
        "An invisible watermark needs at least $minWidth × $minHeight opaque pixels",
    )

    class InsufficientOpaqueAreaException : IllegalArgumentException(
        "The image does not have enough opaque area to carry every invisible watermark bit",
    )

    class UnembeddableImageException : IllegalStateException(
        "Embedded invisible watermark could not be verified after pixel clamping",
    )

    const val BLOCK_SIZE = 8
    const val MAX_SHORT_PAYLOAD_BYTES = 22
    const val SHORT_FRAME_BITS = 392
    const val LONG_FRAME_BITS = 980

    private const val MAGIC_HIGH = 0x4E
    private const val MAGIC_LOW = 0x57
    private const val VERSION = 0x01
    private const val HEADER_BYTES = 4
    private const val CRC_BYTES = 2
    private const val CODED_BITS_PER_BYTE = 14
    private const val CODEWORD_BITS = 7
    private const val MIN_ALPHA = 250
    private const val VOTE_LIMIT = 40f
    private const val EDGE_STEP_FACTOR = 2.5f
    private const val LOW_REDUNDANCY_STEP_LIMIT = 120f
    private const val HIGH_REDUNDANCY = 4
    private const val MIN_BIT_VOTE_FACTOR = 0.5f
    private const val CARRIER_VOTE_FACTOR = 0.12f
    private const val FALLBACK_CARRIER_VOTE_FACTOR = 0.35f
    private val REINFORCE_TARGETS = floatArrayOf(1.0f, 1.35f, 1.75f, 2.25f)
    private val REINFORCE_CAPS = floatArrayOf(96f, 160f, 240f, 360f)
    private const val BIT_STRIDE = 131L
    private const val BIT_OFFSET = 17L
    private const val CHECKPOINT_BLOCK_ROWS = 4
    private const val SCRAMBLE_SEED = 0x4E61_7473_756B_6F57L

    private val NOT_FOUND = InvisibleWatermarkExtractionResult(found = false)

    /** Unit-norm, zero-mean, antisymmetric 8×8 pattern: (basis(2, 3) - basis(3, 2)) / √2, row-major. */
    private val PATTERN: FloatArray = run {
        fun dct(k: Int, n: Int): Double = (if (k == 0) sqrt(1.0 / 8.0) else 0.5) * cos((2 * n + 1) * k * PI / 16.0)
        FloatArray(BLOCK_SIZE * BLOCK_SIZE) { index ->
            val row = index / BLOCK_SIZE
            val column = index % BLOCK_SIZE
            ((dct(2, row) * dct(3, column) - dct(3, row) * dct(2, column)) / sqrt(2.0)).toFloat()
        }
    }

    /** Hamming(7,4) codewords, emitted MSB first as p1 p2 d1 p3 d2 d3 d4. */
    private val CODEWORDS = IntArray(16) { nibble ->
        val d1 = nibble shr 3 and 1
        val d2 = nibble shr 2 and 1
        val d3 = nibble shr 1 and 1
        val d4 = nibble and 1
        val p1 = d1 xor d2 xor d4
        val p2 = d1 xor d3 xor d4
        val p3 = d2 xor d3 xor d4
        (p1 shl 6) or (p2 shl 5) or (d1 shl 4) or (p3 shl 3) or (d2 shl 2) or (d3 shl 1) or d4
    }

    /** Fixed pseudo-random mask, so zero padding and repeated bytes never form a visible periodic texture. */
    private val SCRAMBLE = BooleanArray(LONG_FRAME_BITS) { scrambleBit(it) }

    private enum class Frame(val minPayloadBytes: Int, val maxPayloadBytes: Int) {
        SHORT(1, MAX_SHORT_PAYLOAD_BYTES),
        LONG(MAX_SHORT_PAYLOAD_BYTES + 1, WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES);

        val frameBytes = HEADER_BYTES + maxPayloadBytes + CRC_BYTES
        val bitCount = frameBytes * CODED_BITS_PER_BYTE

        /** The smallest square whose block count covers every coded bit. */
        val minimumSide = ceil(sqrt(bitCount.toDouble())).toInt() * BLOCK_SIZE

        companion object {
            fun forPayload(byteCount: Int): Frame = if (byteCount <= MAX_SHORT_PAYLOAD_BYTES) SHORT else LONG
        }
    }

    fun requiredBlockCount(payloadByteLength: Int): Int {
        require(payloadByteLength in 1..WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES) {
            "Invisible watermark payload must be 1..${WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES} bytes"
        }
        return Frame.forPayload(payloadByteLength).bitCount
    }

    fun minimumDimensionsFor(text: String): Pair<Int, Int> {
        val side = Frame.forPayload(text.toByteArray(Charsets.UTF_8).size).minimumSide
        return side to side
    }

    /**
     * Embeds [text] into [pixels] (ARGB, row stride [width]) in place and verifies extraction before
     * returning. Alpha is never changed.
     *
     * @throws ImageTooSmallException when image dimensions cannot fit enough 8×8 blocks.
     * @throws InsufficientOpaqueAreaException when transparency leaves at least one bit without an opaque carrier.
     * @throws UnembeddableImageException when the embedded payload still cannot be read back after reinforcement.
     */
    fun embed(
        pixels: IntArray,
        width: Int,
        height: Int,
        text: String,
        strength: InvisibleWatermarkStrength,
        checkpoint: () -> Unit = {},
    ) {
        requireGeometry(pixels, width, height)
        val payload = text.toByteArray(Charsets.UTF_8)
        require(payload.size in 1..WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES) {
            "Invisible watermark text must be 1..${WatermarkOptions.MAX_INVISIBLE_TEXT_BYTES} UTF-8 bytes"
        }
        val frame = Frame.forPayload(payload.size)
        val bitCount = frame.bitCount
        val blocksX = width / BLOCK_SIZE
        val blocksY = height / BLOCK_SIZE
        if (blocksX.toLong() * blocksY < bitCount) throw ImageTooSmallException(frame.minimumSide, frame.minimumSide)

        // Pass 1: project every opaque block once and confirm each bit has at least one carrier.
        val projections = FloatArray(blocksX * blocksY)
        val carriers = IntArray(bitCount)
        var usableBlocks = 0
        for (by in 0 until blocksY) {
            if (by % CHECKPOINT_BLOCK_ROWS == 0) checkpoint()
            for (bx in 0 until blocksX) {
                val linear = by * blocksX + bx
                val projection = blockProjection(pixels, width, bx, by)
                projections[linear] = projection
                if (!projection.isNaN()) {
                    carriers[bitIndex(linear, bitCount)]++
                    usableBlocks++
                }
            }
        }
        if (carriers.any { it == 0 }) throw InsufficientOpaqueAreaException()

        // Pass 2: gentle first pass to keep smooth/photo PSNR high, measuring real post-clamping votes.
        val bits = encodeFrame(payload, frame)
        val margin = strength.margin
        val stepLimit = if (usableBlocks >= HIGH_REDUNDANCY * bitCount) {
            // Plenty of carriers: leave extreme edges to the vote instead of ringing visibly.
            margin * EDGE_STEP_FACTOR
        } else {
            LOW_REDUNDANCY_STEP_LIMIT
        }
        val votes = FloatArray(bitCount)
        for (by in 0 until blocksY) {
            if (by % CHECKPOINT_BLOCK_ROWS == 0) checkpoint()
            for (bx in 0 until blocksX) {
                val linear = by * blocksX + bx
                var projection = projections[linear]
                if (projection.isNaN()) continue
                val bit = bitIndex(linear, bitCount)
                val sign = if (bits[bit]) 1f else -1f
                if (projection * sign < margin) {
                    applyStep(pixels, width, bx, by, (sign * margin - projection).coerceIn(-stepLimit, stepLimit))
                    projection = blockProjection(pixels, width, bx, by)
                    projections[linear] = projection
                }
                votes[bit] += projection.coerceIn(-VOTE_LIMIT, VOTE_LIMIT)
            }
        }

        // Pass 3 (closed-loop): reinforce only bits weakened by dense high-contrast strokes or channel clipping.
        val needsBoost = BooleanArray(bitCount)
        for (round in REINFORCE_CAPS.indices) {
            checkpoint()
            val decodedMatches = decodeFrame(votes, frame) == text
            val carrierFactor = if (decodedMatches) CARRIER_VOTE_FACTOR else FALLBACK_CARRIER_VOTE_FACTOR
            var weakBits = 0
            for (bit in 0 until bitCount) {
                val sign = if (bits[bit]) 1f else -1f
                val safeVote = maxOf(margin * MIN_BIT_VOTE_FACTOR, carriers[bit] * margin * carrierFactor)
                val weak = votes[bit] * sign < safeVote
                needsBoost[bit] = weak
                if (weak) weakBits++
            }
            if (decodedMatches && weakBits == 0) break
            if (weakBits == 0) {
                // Rare: every bit met the soft threshold yet the codeword still disagreed; boost all bits once.
                needsBoost.fill(true)
            }
            val roundTarget = minOf(VOTE_LIMIT, margin * REINFORCE_TARGETS[round])
            val roundCap = maxOf(stepLimit, REINFORCE_CAPS[round])
            for (by in 0 until blocksY) {
                if (by % CHECKPOINT_BLOCK_ROWS == 0) checkpoint()
                for (bx in 0 until blocksX) {
                    val linear = by * blocksX + bx
                    val projection = projections[linear]
                    if (projection.isNaN()) continue
                    val bit = bitIndex(linear, bitCount)
                    if (!needsBoost[bit]) continue
                    val sign = if (bits[bit]) 1f else -1f
                    if (projection * sign >= roundTarget) continue
                    val oldVote = projection.coerceIn(-VOTE_LIMIT, VOTE_LIMIT)
                    applyStep(pixels, width, bx, by, (sign * roundTarget - projection).coerceIn(-roundCap, roundCap))
                    val updated = blockProjection(pixels, width, bx, by)
                    projections[linear] = updated
                    votes[bit] += updated.coerceIn(-VOTE_LIMIT, VOTE_LIMIT) - oldVote
                }
            }
        }
        checkpoint()
        if (decodeFrame(votes, frame) != text) throw UnembeddableImageException()
    }

    /** Reads a watermark embedded by [embed]; any mismatch reports `found = false` rather than throwing. */
    fun extract(
        pixels: IntArray,
        width: Int,
        height: Int,
        checkpoint: () -> Unit = {},
    ): InvisibleWatermarkExtractionResult {
        requireGeometry(pixels, width, height)
        val blocksX = width / BLOCK_SIZE
        val blocksY = height / BLOCK_SIZE
        val totalBlocks = blocksX.toLong() * blocksY
        val frames = Frame.entries.filter { totalBlocks >= it.bitCount }
        if (frames.isEmpty()) return NOT_FOUND
        val votes = frames.map { FloatArray(it.bitCount) }
        for (by in 0 until blocksY) {
            if (by % CHECKPOINT_BLOCK_ROWS == 0) checkpoint()
            for (bx in 0 until blocksX) {
                val projection = blockProjection(pixels, width, bx, by)
                if (projection.isNaN()) continue
                // Clipping keeps strong natural edges from outvoting many embedded smooth blocks.
                val vote = projection.coerceIn(-VOTE_LIMIT, VOTE_LIMIT)
                val linear = by * blocksX + bx
                for (index in frames.indices) {
                    val frameVotes = votes[index]
                    frameVotes[bitIndex(linear, frameVotes.size)] += vote
                }
            }
        }
        checkpoint()
        for (index in frames.indices) {
            decodeFrame(votes[index], frames[index])?.let { return InvisibleWatermarkExtractionResult(found = true, text = it) }
        }
        return NOT_FOUND
    }

    private fun requireGeometry(pixels: IntArray, width: Int, height: Int) {
        require(width > 0 && height > 0) { "Image dimensions must be positive" }
        require(width.toLong() * height <= pixels.size) { "Pixel buffer is smaller than $width × $height" }
    }

    /**
     * Consecutive linear block indices step through the frame by a stride coprime to its length, so any
     * run of [bitCount] blocks carries every bit exactly once, and neighbouring blocks carry distant bits.
     */
    private fun bitIndex(linearBlock: Int, bitCount: Int): Int =
        ((linearBlock * BIT_STRIDE + BIT_OFFSET) % bitCount).toInt()

    /** Projection of the block's luminance onto [PATTERN], or NaN when any pixel is not opaque. */
    private fun blockProjection(pixels: IntArray, width: Int, bx: Int, by: Int): Float {
        var sum = 0f
        var rowStart = by * BLOCK_SIZE * width + bx * BLOCK_SIZE
        var patternIndex = 0
        repeat(BLOCK_SIZE) {
            for (column in 0 until BLOCK_SIZE) {
                val pixel = pixels[rowStart + column]
                if (pixel ushr 24 < MIN_ALPHA) return Float.NaN
                val luminance = 0.299f * (pixel shr 16 and 0xFF) + 0.587f * (pixel shr 8 and 0xFF) + 0.114f * (pixel and 0xFF)
                sum += luminance * PATTERN[patternIndex++]
            }
            rowStart += width
        }
        return sum
    }

    private fun applyStep(pixels: IntArray, width: Int, bx: Int, by: Int, step: Float) {
        var rowStart = by * BLOCK_SIZE * width + bx * BLOCK_SIZE
        var patternIndex = 0
        repeat(BLOCK_SIZE) {
            for (column in 0 until BLOCK_SIZE) {
                val delta = (step * PATTERN[patternIndex++]).roundToInt()
                if (delta == 0) continue
                val index = rowStart + column
                val pixel = pixels[index]
                val red = ((pixel shr 16 and 0xFF) + delta).coerceIn(0, 255)
                val green = ((pixel shr 8 and 0xFF) + delta).coerceIn(0, 255)
                val blue = ((pixel and 0xFF) + delta).coerceIn(0, 255)
                pixels[index] = (pixel and ALPHA_MASK) or (red shl 16) or (green shl 8) or blue
            }
            rowStart += width
        }
    }

    /** Returns the scrambled coded bits to embed; true means a positive projection. */
    private fun encodeFrame(payload: ByteArray, frame: Frame): BooleanArray {
        val bytes = ByteArray(frame.frameBytes)
        bytes[0] = MAGIC_HIGH.toByte()
        bytes[1] = MAGIC_LOW.toByte()
        bytes[2] = VERSION.toByte()
        bytes[3] = payload.size.toByte()
        payload.copyInto(bytes, HEADER_BYTES)
        val crc = crc16(bytes, frame.frameBytes - CRC_BYTES)
        bytes[frame.frameBytes - 2] = (crc shr 8).toByte()
        bytes[frame.frameBytes - 1] = crc.toByte()

        val bits = BooleanArray(frame.bitCount)
        bytes.forEachIndexed { byteIndex, value ->
            val unsigned = value.toInt() and 0xFF
            val offset = byteIndex * CODED_BITS_PER_BYTE
            writeCodeword(bits, offset, CODEWORDS[unsigned shr 4])
            writeCodeword(bits, offset + CODEWORD_BITS, CODEWORDS[unsigned and 0x0F])
        }
        for (index in bits.indices) bits[index] = bits[index] xor SCRAMBLE[index]
        return bits
    }

    private fun writeCodeword(bits: BooleanArray, offset: Int, codeword: Int) {
        for (bit in 0 until CODEWORD_BITS) bits[offset + bit] = (codeword shr (CODEWORD_BITS - 1 - bit) and 1) == 1
    }

    private fun decodeFrame(votes: FloatArray, frame: Frame): String? {
        val bytes = ByteArray(frame.frameBytes)
        for (byteIndex in bytes.indices) {
            val offset = byteIndex * CODED_BITS_PER_BYTE
            val high = decodeNibble(votes, offset)
            val low = decodeNibble(votes, offset + CODEWORD_BITS)
            bytes[byteIndex] = ((high shl 4) or low).toByte()
        }
        if (bytes[0] != MAGIC_HIGH.toByte() || bytes[1] != MAGIC_LOW.toByte() || bytes[2] != VERSION.toByte()) return null
        val length = bytes[3].toInt() and 0xFF
        if (length !in frame.minPayloadBytes..frame.maxPayloadBytes) return null
        val paddingEnd = HEADER_BYTES + frame.maxPayloadBytes
        for (index in HEADER_BYTES + length until paddingEnd) if (bytes[index].toInt() != 0) return null
        val storedCrc = (bytes[paddingEnd].toInt() and 0xFF shl 8) or (bytes[paddingEnd + 1].toInt() and 0xFF)
        if (crc16(bytes, paddingEnd) != storedCrc) return null
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, HEADER_BYTES, length))
                .toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    /**
     * Maximum-likelihood soft decision over all 16 codewords: corrects any single hard error and
     * weighs each coded bit by its accumulated vote, treating bits without votes as erasures.
     */
    private fun decodeNibble(votes: FloatArray, offset: Int): Int {
        var best = 0
        var bestScore = Float.NEGATIVE_INFINITY
        for (nibble in CODEWORDS.indices) {
            val codeword = CODEWORDS[nibble]
            var score = 0f
            for (bit in 0 until CODEWORD_BITS) {
                val index = offset + bit
                // A positive value favours a coded 1 once the scramble mask is undone.
                val soft = if (SCRAMBLE[index]) -votes[index] else votes[index]
                score += if (codeword shr (CODEWORD_BITS - 1 - bit) and 1 == 1) soft else -soft
            }
            if (score > bestScore) {
                bestScore = score
                best = nibble
            }
        }
        return best
    }

    /** CRC-16/CCITT-FALSE: polynomial 0x1021, initial value 0xFFFF. */
    private fun crc16(bytes: ByteArray, length: Int): Int {
        var crc = 0xFFFF
        for (index in 0 until length) {
            crc = crc xor ((bytes[index].toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }

    /** SplitMix64 finalizer of the bit index; a fixed seed keeps embedding and extraction in step. */
    private fun scrambleBit(index: Int): Boolean {
        var z = SCRAMBLE_SEED + index * GOLDEN_GAMMA
        z = (z xor (z ushr 30)) * MIX_1
        z = (z xor (z ushr 27)) * MIX_2
        z = z xor (z ushr 31)
        return z < 0
    }

    private const val ALPHA_MASK = -0x1000000
    private const val GOLDEN_GAMMA = -0x61C8864680B583EBL
    private const val MIX_1 = -0x40A7B892E31B1A47L
    private const val MIX_2 = -0x6B2FB644ECCEEE15L
}
