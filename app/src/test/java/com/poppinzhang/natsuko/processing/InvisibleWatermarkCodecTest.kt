package com.poppinzhang.natsuko.processing

import com.poppinzhang.natsuko.model.InvisibleWatermarkExtractionResult
import com.poppinzhang.natsuko.model.InvisibleWatermarkStrength
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class InvisibleWatermarkCodecTest {
    @Test
    fun frameSizesAndMinimumDimensionsFollowThePayloadLength() {
        assertEquals(392, InvisibleWatermarkCodec.requiredBlockCount(1))
        assertEquals(392, InvisibleWatermarkCodec.requiredBlockCount(22))
        assertEquals(980, InvisibleWatermarkCodec.requiredBlockCount(23))
        assertEquals(980, InvisibleWatermarkCodec.requiredBlockCount(64))
        assertThrows(IllegalArgumentException::class.java) { InvisibleWatermarkCodec.requiredBlockCount(0) }
        assertThrows(IllegalArgumentException::class.java) { InvisibleWatermarkCodec.requiredBlockCount(65) }

        assertEquals(160 to 160, InvisibleWatermarkCodec.minimumDimensionsFor("a".repeat(22)))
        assertEquals(160 to 160, InvisibleWatermarkCodec.minimumDimensionsFor("水印测试七个字"))
        assertEquals(256 to 256, InvisibleWatermarkCodec.minimumDimensionsFor("a".repeat(23)))
        assertEquals(256 to 256, InvisibleWatermarkCodec.minimumDimensionsFor("水印测试八个字符"))
        assertEquals(256 to 256, InvisibleWatermarkCodec.minimumDimensionsFor("a".repeat(64)))
    }

    @Test
    fun multilingualPayloadsRoundTrip() {
        val texts = listOf(
            "Natsuko © 2026",
            "版权所有·夏子",
            "版權所有，請勿轉載",
            "無断転載禁止・ナツ子",
            "무단 전재 금지",
            "🌸✨📷 Natsuko",
            "混合 Mixed 혼합 ミックス 🌸",
        )
        val source = texture(320, 288, seed = 7)
        for (text in texts) {
            assertTrue(text, text.toByteArray().size <= 64)
            assertRoundTrip(source, 320, 288, text, InvisibleWatermarkStrength.MEDIUM)
        }
    }

    @Test
    fun payloadLengthBoundariesRoundTrip() {
        val short22 = "a".repeat(22)
        val long23 = "b".repeat(23)
        val max64 = "Natsuko-" + "0123456789abcdef".repeat(3) + "ZENSHU!!"
        assertEquals(64, max64.toByteArray().size)
        val max64Cjk = "全".repeat(21) + "!"
        assertEquals(64, max64Cjk.toByteArray().size)
        val max64Emoji = "🎨".repeat(16)
        assertEquals(64, max64Emoji.toByteArray().size)

        assertRoundTrip(gray(160, 160), 160, 160, short22, InvisibleWatermarkStrength.MEDIUM)
        assertRoundTrip(texture(160, 160, seed = 3), 160, 160, short22, InvisibleWatermarkStrength.MEDIUM)
        for (text in listOf(long23, max64, max64Cjk, max64Emoji)) {
            assertRoundTrip(gray(256, 256), 256, 256, text, InvisibleWatermarkStrength.MEDIUM)
            assertRoundTrip(texture(256, 256, seed = 4), 256, 256, text, InvisibleWatermarkStrength.MEDIUM)
        }
    }

    @Test
    fun payloadOutsideTheSupportedByteRangeIsRejected() {
        val pixels = gray(256, 256)
        assertThrows(IllegalArgumentException::class.java) {
            InvisibleWatermarkCodec.embed(pixels, 256, 256, "", InvisibleWatermarkStrength.MEDIUM)
        }
        assertThrows(IllegalArgumentException::class.java) {
            InvisibleWatermarkCodec.embed(pixels, 256, 256, "a".repeat(65), InvisibleWatermarkStrength.MEDIUM)
        }
        assertThrows(IllegalArgumentException::class.java) {
            InvisibleWatermarkCodec.embed(pixels, 256, 256, "🎨".repeat(17), InvisibleWatermarkStrength.MEDIUM)
        }
        assertArrayEquals("Rejected input must not modify pixels", gray(256, 256), pixels)
    }

    @Test
    fun flatColorsRoundTripAtEveryStrength() {
        val colors = listOf(0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFF808080.toInt(), 0xFF3366CC.toInt(), 0xFFFF0000.toInt())
        for (color in colors) {
            for (strength in InvisibleWatermarkStrength.entries) {
                val source = IntArray(320 * 240) { color }
                assertRoundTrip(source, 320, 240, "Natsuko 夏子", strength)
                assertRoundTrip(source, 320, 240, "A longer flat-color watermark payload", strength)
            }
        }
    }

    @Test
    fun gradientAndTexturedImagesRoundTripAtEveryStrength() {
        val images = listOf(
            "gradient" to gradient(512, 384),
            "texture" to texture(512, 384, seed = 11),
            "noise" to noise(512, 384, seed = 12, amplitude = 40),
        )
        for ((name, source) in images) {
            for (strength in InvisibleWatermarkStrength.entries) {
                assertRoundTrip(source, 512, 384, "© Natsuko · $name", strength)
                assertRoundTrip(source, 512, 384, "長いペイロードもテクスチャ上で読み取れる", strength)
            }
        }
    }

    @Test
    fun nonSquareAspectRatiosRoundTrip() {
        for ((width, height) in listOf(640 to 128, 128 to 640, 1000 to 64, 64 to 1000, 333 to 251)) {
            val source = texture(width, height, seed = width + height)
            assertRoundTrip(source, width, height, "wide-or-tall", InvisibleWatermarkStrength.MEDIUM)
            if (width / 8 * (height / 8) >= 980) {
                assertRoundTrip(source, width, height, "A long payload spread over a narrow strip", InvisibleWatermarkStrength.MEDIUM)
            }
        }
    }

    @Test
    fun pixelsOutsideTheBlockGridAreLeftUntouched() {
        val width = 333
        val height = 251
        val source = texture(width, height, seed = 5)
        val marked = source.copyOf()
        InvisibleWatermarkCodec.embed(marked, width, height, "edge", InvisibleWatermarkStrength.HIGH)
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x >= width / 8 * 8 || y >= height / 8 * 8) {
                    assertEquals("($x, $y)", source[y * width + x], marked[y * width + x])
                }
            }
        }
    }

    @Test
    fun watermarkIsImperceptibleOnSmoothImages() {
        val width = 512
        val height = 512
        for ((name, source) in listOf("gradient" to gradient(width, height), "gray" to gray(width, height))) {
            val low = embedded(source, width, height, "Natsuko", InvisibleWatermarkStrength.LOW)
            val medium = embedded(source, width, height, "Natsuko", InvisibleWatermarkStrength.MEDIUM)
            val lowPsnr = psnr(source, low)
            val mediumPsnr = psnr(source, medium)
            assertTrue("$name LOW PSNR $lowPsnr", lowPsnr > 42.0)
            assertTrue("$name MEDIUM PSNR $mediumPsnr", mediumPsnr > 38.0)
        }
        val screenshot = screenshot(width, height)
        val screenshotPsnr = psnr(screenshot, embedded(screenshot, width, height, "Natsuko", InvisibleWatermarkStrength.MEDIUM))
        assertTrue("screenshot MEDIUM PSNR $screenshotPsnr", screenshotPsnr > 38.0)
    }

    @Test
    fun strongerEmbeddingChangesMore() {
        val source = gradient(256, 256)
        val psnrs = InvisibleWatermarkStrength.entries.map { psnr(source, embedded(source, 256, 256, "Natsuko", it)) }
        assertTrue(psnrs.toString(), psnrs[0] > psnrs[1] && psnrs[1] > psnrs[2])
    }

    @Test
    fun unwatermarkedImagesReportNothing() {
        val images = listOf(
            gray(512, 512),
            IntArray(512 * 512) { 0xFFFFFFFF.toInt() },
            IntArray(512 * 512) { 0xFF000000.toInt() },
            gradient(512, 512),
            texture(512, 512, seed = 21),
            screenshot(512, 512),
        ) + (1..8).map { noise(512, 512, seed = 100 + it, amplitude = 127) }
        images.forEach { pixels ->
            assertEquals(InvisibleWatermarkExtractionResult(found = false), InvisibleWatermarkCodec.extract(pixels, 512, 512))
        }
    }

    @Test
    fun imagesTooSmallToHoldAFrameReportNothing() {
        assertFalse(InvisibleWatermarkCodec.extract(gray(8, 8), 8, 8).found)
        assertFalse(InvisibleWatermarkCodec.extract(gray(7, 300), 7, 300).found)
        assertFalse(InvisibleWatermarkCodec.extract(gray(150, 150), 150, 150).found)
    }

    @Test
    fun tooSmallImageThrowsWithTheRequiredDimensions() {
        val small = gray(159, 160)
        val shortError = assertThrows(InvisibleWatermarkCodec.ImageTooSmallException::class.java) {
            InvisibleWatermarkCodec.embed(small, 159, 160, "short", InvisibleWatermarkStrength.MEDIUM)
        }
        assertEquals(160, shortError.minWidth)
        assertEquals(160, shortError.minHeight)
        assertArrayEquals(gray(159, 160), small)

        val longError = assertThrows(InvisibleWatermarkCodec.ImageTooSmallException::class.java) {
            InvisibleWatermarkCodec.embed(gray(160, 160), 160, 160, "a".repeat(23), InvisibleWatermarkStrength.MEDIUM)
        }
        assertEquals(256, longError.minWidth)
        assertEquals(256, longError.minHeight)
    }

    @Test
    fun transparentPixelsAndAlphaArePreserved() {
        val width = 320
        val height = 320
        val source = texture(width, height, seed = 31)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val alpha = when {
                    x < 24 || y < 24 || x >= width - 24 || y >= height - 24 -> 0
                    x in 100..140 -> 128
                    y in 200..203 -> 252
                    else -> 255
                }
                val index = y * width + x
                source[index] = (alpha shl 24) or (source[index] and 0xFFFFFF)
            }
        }
        val marked = embedded(source, width, height, "Transparent ✓", InvisibleWatermarkStrength.MEDIUM)
        for (index in source.indices) {
            assertEquals(source[index] ushr 24, marked[index] ushr 24)
        }
        // Blocks with any pixel below alpha 250 keep their colors as well.
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (x < 24 || y < 24 || x >= width - 24 || y >= height - 24 || x in 96..143) {
                    assertEquals("($x, $y)", source[y * width + x], marked[y * width + x])
                }
            }
        }
        assertEquals("Transparent ✓", InvisibleWatermarkCodec.extract(marked, width, height).text)
    }

    @Test
    fun mostlyTransparentImageReportsInsufficientOpaqueArea() {
        val width = 512
        val height = 512
        val pixels = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if (x < 64 && y < 64) 0xFF808080.toInt() else 0x00808080
        }
        assertThrows(InvisibleWatermarkCodec.InsufficientOpaqueAreaException::class.java) {
            InvisibleWatermarkCodec.embed(pixels, width, height, "hidden", InvisibleWatermarkStrength.MEDIUM)
        }
    }

    @Test
    fun denseHighContrastPatternsRoundTripAtEveryStrength() {
        val patterns = listOf(
            "text-strokes-400x300" to Triple(400, 300, blackStrokesOnWhite(400, 300, seed = 101)),
            "text-strokes-720x1280" to Triple(720, 1280, blackStrokesOnWhite(720, 1280, seed = 102)),
            "halftone-512x384" to Triple(512, 384, halftoneDots(512, 384)),
            "qr-modules-512x384" to Triple(512, 384, binaryModules(512, 384, moduleSize = 6, seed = 103)),
            "diagonal-stripes-512x384" to Triple(512, 384, diagonalStripes(512, 384)),
        )
        val payloads = listOf("Natsuko 2026", "Natsuko · 広瀬ナツ子 · 夏子的长帧隐水印 🌻")
        for ((name, data) in patterns) {
            val (width, height, source) = data
            for (payload in payloads) {
                for (strength in InvisibleWatermarkStrength.entries) {
                    val marked = embedded(source, width, height, payload, strength)
                    assertEquals(
                        "$name $strength '$payload'",
                        InvisibleWatermarkExtractionResult(found = true, text = payload),
                        InvisibleWatermarkCodec.extract(marked, width, height),
                    )
                }
            }
        }
    }

    @Test
    fun watermarkSurvivesJpegRecompressionAndNoise() {
        val width = 512
        val height = 384
        val cases = listOf(
            Triple(InvisibleWatermarkStrength.LOW, 90, texture(width, height, seed = 41)),
            Triple(InvisibleWatermarkStrength.MEDIUM, 75, texture(width, height, seed = 42)),
            Triple(InvisibleWatermarkStrength.MEDIUM, 75, gradient(width, height)),
            Triple(InvisibleWatermarkStrength.MEDIUM, 75, screenshot(width, height)),
            Triple(InvisibleWatermarkStrength.HIGH, 60, texture(width, height, seed = 43)),
        )
        for ((strength, quality, source) in cases) {
            for (text in listOf("Natsuko 2026", "JPEG で再圧縮しても読み取れる隐水印 ✓")) {
                val marked = embedded(source, width, height, text, strength)
                val attacked = addNoise(simulateJpeg(marked, width, height, quality), seed = quality, amplitude = 2)
                assertEquals(
                    "$strength at JPEG quality $quality",
                    text,
                    InvisibleWatermarkCodec.extract(attacked, width, height).text,
                )
            }
        }
    }

    @Test
    fun smallImageWithSingleCarrierBlocksSurvivesMildNoise() {
        val source = texture(160, 160, seed = 51)
        val marked = embedded(source, 160, 160, "tiny", InvisibleWatermarkStrength.MEDIUM)
        assertEquals("tiny", InvisibleWatermarkCodec.extract(addNoise(marked, seed = 5, amplitude = 2), 160, 160).text)
    }

    @Test
    fun croppingFromTheBottomKeepsTheWatermarkReadable() {
        val width = 512
        val height = 512
        val marked = embedded(texture(width, height, seed = 61), width, height, "cropped", InvisibleWatermarkStrength.MEDIUM)
        val croppedHeight = 300
        val cropped = marked.copyOf(width * croppedHeight)
        assertEquals("cropped", InvisibleWatermarkCodec.extract(cropped, width, croppedHeight).text)
    }

    @Test
    fun embeddingIsDeterministicAndANewWatermarkReplacesTheOld() {
        val source = texture(384, 384, seed = 71)
        val first = embedded(source, 384, 384, "first", InvisibleWatermarkStrength.MEDIUM)
        assertArrayEquals(first, embedded(source, 384, 384, "first", InvisibleWatermarkStrength.MEDIUM))
        val replaced = embedded(first, 384, 384, "second watermark text", InvisibleWatermarkStrength.MEDIUM)
        assertEquals("second watermark text", InvisibleWatermarkCodec.extract(replaced, 384, 384).text)
    }

    @Test
    fun checkpointRunsPeriodicallyAndCanCancel() {
        var calls = 0
        val pixels = texture(512, 512, seed = 81)
        InvisibleWatermarkCodec.embed(pixels, 512, 512, "checkpoint", InvisibleWatermarkStrength.MEDIUM) { calls++ }
        assertTrue("embed checkpoints: $calls", calls >= 2 * (512 / 8 / 4))
        calls = 0
        InvisibleWatermarkCodec.extract(pixels, 512, 512) { calls++ }
        assertTrue("extract checkpoints: $calls", calls >= 512 / 8 / 4)

        var remaining = 5
        assertThrows(CancellationException::class.java) {
            InvisibleWatermarkCodec.extract(pixels, 512, 512) {
                if (--remaining == 0) throw CancellationException("cancelled")
            }
        }
    }

    @Test
    fun invalidGeometryIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { InvisibleWatermarkCodec.extract(IntArray(10), 0, 10) }
        assertThrows(IllegalArgumentException::class.java) { InvisibleWatermarkCodec.extract(IntArray(10), 4, 4) }
    }

    private fun assertRoundTrip(source: IntArray, width: Int, height: Int, text: String, strength: InvisibleWatermarkStrength) {
        val marked = embedded(source, width, height, text, strength)
        for (index in source.indices) {
            assertEquals("Alpha must never change", source[index] ushr 24, marked[index] ushr 24)
        }
        assertEquals(
            "$strength ${width}x$height '$text'",
            InvisibleWatermarkExtractionResult(found = true, text = text),
            InvisibleWatermarkCodec.extract(marked, width, height),
        )
    }

    private fun embedded(source: IntArray, width: Int, height: Int, text: String, strength: InvisibleWatermarkStrength): IntArray =
        source.copyOf().also { InvisibleWatermarkCodec.embed(it, width, height, text, strength) }

    private fun gray(width: Int, height: Int) = IntArray(width * height) { 0xFF808080.toInt() }

    private fun gradient(width: Int, height: Int) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        argb(
            x * 255.0 / (width - 1),
            y * 255.0 / (height - 1),
            128.0 + 64.0 * (x + y) / (width + height) - 32.0,
        )
    }

    /** Photo-like content: smooth shading, mid-frequency structure, fine grain, and a few hard edges. */
    private fun texture(width: Int, height: Int, seed: Int): IntArray {
        val random = Random(seed)
        return IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            var value = 120.0 + 50.0 * sin(x / 23.0) * cos(y / 31.0) + 25.0 * sin((x + 2 * y) / 7.3) +
                random.nextInt(-12, 13)
            if ((x / 97 + y / 61) % 3 == 0) value += 60.0
            argb(value + 20.0 * sin(y / 40.0), value, value - 15.0 * cos(x / 50.0))
        }
    }

    private fun noise(width: Int, height: Int, seed: Int, amplitude: Int): IntArray {
        val random = Random(seed)
        return IntArray(width * height) {
            argb(
                128.0 + random.nextInt(-amplitude, amplitude + 1),
                128.0 + random.nextInt(-amplitude, amplitude + 1),
                128.0 + random.nextInt(-amplitude, amplitude + 1),
            )
        }
    }

    /** White background with dark text-like bars and a colored header, typical of screenshots. */
    private fun screenshot(width: Int, height: Int) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        when {
            y < 48 -> 0xFF1E88E5.toInt()
            y % 28 in 10..17 && x in 24 until width - 24 - (y * 37 % 90) -> 0xFF202124.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
    }

    /** Dense high-contrast black glyph-like strokes on pure white, worst case for DCT clipping. */
    private fun blackStrokesOnWhite(width: Int, height: Int, seed: Int): IntArray {
        val random = Random(seed)
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        repeat(width * height / 60) {
            val x = random.nextInt(width - 4)
            val y = random.nextInt(height - 6)
            val strokeWidth = 1 + random.nextInt(3)
            val strokeHeight = 1 + random.nextInt(5)
            for (yy in y until y + strokeHeight) {
                for (xx in x until x + strokeWidth) {
                    pixels[yy * width + xx] = 0xFF000000.toInt()
                }
            }
        }
        return pixels
    }

    /** Binary 6 px halftone dot screen with high mid-frequency energy. */
    private fun halftoneDots(width: Int, height: Int) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        val dx = (x % 6) - 2.5
        val dy = (y % 6) - 2.5
        if (sqrt(dx * dx + dy * dy) < 1.2 + 1.6 * x / width) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    /** Random QR-like binary square modules. */
    private fun binaryModules(width: Int, height: Int, moduleSize: Int, seed: Int): IntArray {
        val random = Random(seed)
        val cols = width / moduleSize + 1
        val rows = height / moduleSize + 1
        val modules = BooleanArray(cols * rows) { random.nextBoolean() }
        return IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if (modules[(y / moduleSize) * cols + x / moduleSize]) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
    }

    /** High-contrast 3 px diagonal stripes. */
    private fun diagonalStripes(width: Int, height: Int) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        if (((x + y) / 3) % 2 == 0) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun argb(red: Double, green: Double, blue: Double): Int =
        (0xFF shl 24) or (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)

    private fun channel(value: Double): Int = value.roundToInt().coerceIn(0, 255)

    private fun psnr(original: IntArray, changed: IntArray): Double {
        var squared = 0.0
        for (index in original.indices) {
            for (shift in intArrayOf(16, 8, 0)) {
                val difference = (original[index] shr shift and 0xFF) - (changed[index] shr shift and 0xFF)
                squared += difference * difference
            }
        }
        val mse = squared / (original.size * 3)
        return if (mse == 0.0) Double.POSITIVE_INFINITY else 10.0 * log10(255.0 * 255.0 / mse)
    }

    private fun addNoise(pixels: IntArray, seed: Int, amplitude: Int): IntArray {
        val random = Random(seed)
        return IntArray(pixels.size) { index ->
            val pixel = pixels[index]
            val alpha = pixel and -0x1000000
            val red = ((pixel shr 16 and 0xFF) + random.nextInt(-amplitude, amplitude + 1)).coerceIn(0, 255)
            val green = ((pixel shr 8 and 0xFF) + random.nextInt(-amplitude, amplitude + 1)).coerceIn(0, 255)
            val blue = ((pixel and 0xFF) + random.nextInt(-amplitude, amplitude + 1)).coerceIn(0, 255)
            alpha or (red shl 16) or (green shl 8) or blue
        }
    }

    /** Baseline JPEG round trip without chroma subsampling: YCbCr, 8×8 DCT, quantization, inverse. */
    private fun simulateJpeg(pixels: IntArray, width: Int, height: Int, quality: Int): IntArray {
        val scale = if (quality < 50) 5000 / quality else 200 - 2 * quality
        fun table(base: IntArray) = IntArray(64) { ((base[it] * scale + 50) / 100).coerceIn(1, 255) }
        val luma = FloatArray(pixels.size)
        val cb = FloatArray(pixels.size)
        val cr = FloatArray(pixels.size)
        for (index in pixels.indices) {
            val red = (pixels[index] shr 16 and 0xFF).toFloat()
            val green = (pixels[index] shr 8 and 0xFF).toFloat()
            val blue = (pixels[index] and 0xFF).toFloat()
            luma[index] = 0.299f * red + 0.587f * green + 0.114f * blue
            cb[index] = -0.168736f * red - 0.331264f * green + 0.5f * blue + 128f
            cr[index] = 0.5f * red - 0.418688f * green - 0.081312f * blue + 128f
        }
        quantize(luma, width, height, table(LUMA_TABLE))
        quantize(cb, width, height, table(CHROMA_TABLE))
        quantize(cr, width, height, table(CHROMA_TABLE))
        return IntArray(pixels.size) { index ->
            val y = luma[index].toDouble()
            val blueDifference = cb[index] - 128.0
            val redDifference = cr[index] - 128.0
            (pixels[index] and -0x1000000) or
                (channel(y + 1.402 * redDifference) shl 16) or
                (channel(y - 0.344136 * blueDifference - 0.714136 * redDifference) shl 8) or
                channel(y + 1.772 * blueDifference)
        }
    }

    private fun quantize(plane: FloatArray, width: Int, height: Int, table: IntArray) {
        val block = DoubleArray(64)
        val temp = DoubleArray(64)
        for (by in 0 until height / 8) {
            for (bx in 0 until width / 8) {
                for (r in 0 until 8) for (c in 0 until 8) block[r * 8 + c] = plane[(by * 8 + r) * width + bx * 8 + c] - 128.0
                transform(block, temp, inverse = false)
                for (k in 0 until 64) block[k] = (block[k] / table[k]).roundToInt() * table[k].toDouble()
                transform(block, temp, inverse = true)
                for (r in 0 until 8) for (c in 0 until 8) plane[(by * 8 + r) * width + bx * 8 + c] = (block[r * 8 + c] + 128.0).toFloat()
            }
        }
    }

    /** Separable orthonormal 8×8 DCT-II (or its inverse) in place; [temp] is scratch space. */
    private fun transform(block: DoubleArray, temp: DoubleArray, inverse: Boolean) {
        fun basis(k: Int, n: Int) = DCT[k * 8 + n]
        for (r in 0 until 8) for (k in 0 until 8) {
            var sum = 0.0
            for (n in 0 until 8) sum += block[r * 8 + n] * if (inverse) basis(n, k) else basis(k, n)
            temp[r * 8 + k] = sum
        }
        for (c in 0 until 8) for (k in 0 until 8) {
            var sum = 0.0
            for (n in 0 until 8) sum += temp[n * 8 + c] * if (inverse) basis(n, k) else basis(k, n)
            block[k * 8 + c] = sum
        }
    }

    private companion object {
        val DCT = DoubleArray(64) { index ->
            val k = index / 8
            val n = index % 8
            (if (k == 0) sqrt(1.0 / 8.0) else 0.5) * cos((2 * n + 1) * k * PI / 16.0)
        }
        val LUMA_TABLE = intArrayOf(
            16, 11, 10, 16, 24, 40, 51, 61,
            12, 12, 14, 19, 26, 58, 60, 55,
            14, 13, 16, 24, 40, 57, 69, 56,
            14, 17, 22, 29, 51, 87, 80, 62,
            18, 22, 37, 56, 68, 109, 103, 77,
            24, 35, 55, 64, 81, 104, 113, 92,
            49, 64, 78, 87, 103, 121, 120, 101,
            72, 92, 95, 98, 112, 100, 103, 99,
        )
        val CHROMA_TABLE = IntArray(64) { index ->
            val row = index / 8
            val column = index % 8
            when {
                row < 4 && column < 4 -> intArrayOf(17, 18, 24, 47, 18, 21, 26, 66, 24, 26, 56, 99, 47, 66, 99, 99)[row * 4 + column]
                else -> 99
            }
        }
    }
}
