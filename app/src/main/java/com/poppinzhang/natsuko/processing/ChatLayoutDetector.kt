package com.poppinzhang.natsuko.processing

import kotlin.math.abs
import kotlin.math.roundToInt

/** Exclusive pixel bounds in the layout sample. The same geometry works on either side. */
internal data class ChatBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    fun mirror(imageWidth: Int) = ChatBox(imageWidth - right, top, imageWidth - left, bottom)
}

internal data class ChatIdentity(val avatar: ChatBox, val nickname: ChatBox?)
internal data class ChatLayout(val identities: List<ChatIdentity> = emptyList(), val composerTop: Int? = null)

/** Identifies chat controls and sender tiles by geometry. Only coordinates leave this pass. */
internal fun findChatLayout(
    width: Int,
    height: Int,
    readRow: (Int, IntArray) -> Unit,
    checkActive: () -> Unit,
): ChatLayout {
    if (width < 120 || height < width) return ChatLayout()
    val row = IntArray(width)
    // Chat canvas usually reaches both outer margins. Require a common flat background.
    val colors = mutableMapOf<Int, Int>()
    val inset = width / 100
    val marginColumns = intArrayOf(inset, width - 1 - inset)
    var samples = 0
    for (y in 0 until height step maxOf(1, height / 128)) {
        checkActive()
        readRow(y, row)
        for (x in marginColumns) {
            val rgb = row[x]
            colors[rgb] = (colors[rgb] ?: 0) + 1
            samples++
        }
    }
    val background = colors.maxByOrNull { it.value } ?: return ChatLayout()
    if (background.value < samples / 3) return ChatLayout()
    val mask = ByteArray(width * height)
    for (y in 0 until height) {
        checkActive()
        readRow(y, row)
        for (x in row.indices) {
            val pixel = row[x]
            if (pixel != background.key && colorDistance(pixel, background.key) >= 12) {
                mask[y * width + x] = 1
            }
        }
    }

    val messages = listOf(false, true).flatMap { mirrored ->
        ChatMargin(mask, width, height, mirrored).messages(checkActive)
    }
    val identities = messages.filter { candidate ->
        // A pointed bubble is distinctive on its own. A photograph or flat message tile
        // also needs an independently aligned chat row elsewhere on the canvas.
        candidate.pointed || messages.any { other ->
            (other.pointed || other.mirrored != candidate.mirrored) &&
                (other.avatar.bottom < candidate.avatar.top || candidate.avatar.bottom < other.avatar.top) &&
                abs(other.avatar.width - candidate.avatar.width) <= candidate.avatar.width * 0.14 &&
                abs(other.avatar.left - candidate.avatar.left) <= candidate.avatar.width * 0.16
        }
    }.map {
        fun orient(box: ChatBox) = if (it.mirrored) box.mirror(width) else box
        ChatIdentity(orient(it.avatar), it.nickname?.let(::orient))
    }
    val lastAvatar = identities.maxOfOrNull { it.avatar.bottom } ?: return ChatLayout()
    val composer = findComposerTop(width, height, lastAvatar, background.key, readRow)
    return ChatLayout(identities, composer)
}

// In a confirmed chat, the smiley button can trigger Android's frontal-face detector.
// Require a full-width bar after the messages, a wide input field and controls on both sides.
private fun findComposerTop(
    width: Int, height: Int, lastAvatar: Int, background: Int, readRow: (Int, IntArray) -> Unit,
): Int? {
    val row = IntArray(width)
    var top = -1
    var fieldRows = 0
    for (y in maxOf(lastAvatar, height - width / 3) until height) {
        readRow(y, row)
        val bar = row[width / 100]
        if (colorDistance(bar, background) < 6 || colorDistance(row[width - 1 - width / 100], bar) > 5) {
            top = -1
            fieldRows = 0
            continue
        }
        if (top < 0) {
            if (row.count { colorDistance(it, bar) <= 5 } >= width * 0.95) top = y
            continue
        }
        val field = row[width / 4]
        val center = width / 4 until width * 2 / 3
        if (colorDistance(field, bar) >= 6 && center.count { colorDistance(row[it], field) <= 5 } >= width * 0.25 &&
            (width / 50 until width / 9).any { colorDistance(row[it], bar) > 35 } &&
            (width * 4 / 5 until width * 49 / 50).any { colorDistance(row[it], bar) > 35 }) {
            if (++fieldRows >= maxOf(2, width / 80)) return top
        }
    }
    return null
}

private fun colorDistance(a: Int, b: Int) = maxOf(
    abs((a and 255) - (b and 255)),
    abs(((a ushr 8) and 255) - ((b ushr 8) and 255)),
    abs(((a ushr 16) and 255) - ((b ushr 16) and 255)),
)

private data class ChatMessage(
    val avatar: ChatBox,
    val nickname: ChatBox?,
    val pointed: Boolean,
    val mirrored: Boolean,
)

private class ChatMargin(
    private val mask: ByteArray,
    private val width: Int,
    private val height: Int,
    private val mirrored: Boolean,
) {
    private fun ink(x: Int, y: Int) = mask[y * width + if (mirrored) width - x - 1 else x].toInt() != 0

    fun messages(checkActive: () -> Unit): List<ChatMessage> {
        // Flood fill just the outer gutter. This finds the square tile independently of the
        // artwork inside it, including non-human avatars, without retaining image patches.
        val gutter = width / 4
        val stride = gutter + 2
        val unvisited = ByteArray(stride * (height + 2))
        for (y in 0 until height) {
            checkActive()
            for (x in 0 until gutter) if (ink(x, y)) unvisited[(y + 1) * stride + x + 1] = 1
        }
        val queue = IntArray(gutter * height)
        val offsets = intArrayOf(-1, 1, -stride, stride)
        val result = mutableListOf<ChatMessage>()
        for (y in 0 until height) {
            checkActive()
            for (x in 0 until gutter) {
                val start = (y + 1) * stride + x + 1
                if (unvisited[start].toInt() == 0) continue
                queue[0] = start
                unvisited[start] = 0
                var next = 0
                var size = 1
                var left = x
                var right = x
                var bottom = y
                while (next < size) {
                    if (next % 16384 == 0 && next != 0) checkActive()
                    val point = queue[next++]
                    val column = point % stride - 1
                    left = minOf(left, column)
                    right = maxOf(right, column)
                    bottom = maxOf(bottom, point / stride - 1)
                    for (offset in offsets) {
                        val neighbor = point + offset
                        if (unvisited[neighbor].toInt() == 0) continue
                        unvisited[neighbor] = 0
                        queue[size++] = neighbor
                    }
                }
                val tile = ChatBox(left, y, right + 1, bottom + 1)
                if (left == 0 || left > width * 0.075 || y == 0 || bottom == height - 1 ||
                    tile.width !in (width * 0.055).roundToInt()..(width * 0.16).roundToInt() ||
                    abs(tile.width - tile.height) > tile.width * 0.12 ||
                    size < tile.width * tile.height * 0.60 || !squareCorners(tile)) continue
                messageBeside(tile)?.let(result::add)
            }
        }
        return result
    }

    // Small toolbar controls are often circular. A rounded square retains ink in the corners.
    private fun squareCorners(tile: ChatBox): Boolean {
        val inset = maxOf(1, tile.width / 8)
        val xs = intArrayOf(tile.left + inset, tile.right - 1 - inset)
        val ys = intArrayOf(tile.top + inset, tile.bottom - 1 - inset)
        return xs.sumOf { x -> ys.count { y -> ink(x, y) } } >= 3
    }

    private fun messageBeside(tile: ChatBox): ChatMessage? {
        val side = tile.width
        val firstY = maxOf(0, tile.top - side / 10)
        val endY = minOf(height, tile.top + side * 3 / 2)
        val firstX = tile.right + maxOf(1, side / 14)
        val lastX = tile.right + side / 2
        val probe = maxOf(4, side / 2)
        // Sparse glyphs on the canvas do not form a message surface. Look for a vertically
        // sustained filled block and measure its edge facing the avatar on each scanline.
        val edges = IntArray(endY - firstY) { -1 }
        var previous = -1
        for (y in firstY until endY) {
            var x = firstX
            while (x <= lastX && !ink(x, y)) x++
            if (x > lastX) continue
            var filled = 0
            for (i in x until x + probe) if (ink(i, y)) filled++
            if (filled < probe * 0.85) continue
            val index = y - firstY
            // A few rows can match the canvas inside pale photos or antialiased lettering.
            if (previous >= 0 && index - previous <= maxOf(2, side / 12) &&
                abs(x - edges[previous]) <= maxOf(2, side / 10)) {
                for (i in previous + 1 until index) edges[i] = (edges[previous] + x) / 2
            }
            edges[index] = x
            previous = index
        }

        var start = 0
        while (start < edges.size) {
            if (edges[start] < 0) {
                start++
                continue
            }
            var end = start + 1
            while (end < edges.size && edges[end] >= 0) end++
            if (end - start >= side * 0.48 && firstY + start <= tile.top + side * 0.72) {
                val section = edges.copyOfRange(start, end)
                val edge = section.sortedArray()[section.size / 2]
                if (section.count { abs(it - edge) <= maxOf(1, side / 20) } >= section.size * 0.55) {
                    // A bubble tail protrudes toward the avatar and then returns to the same edge.
                    val pointed = hasBubbleTail(section, edge, side)
                    val nickname = nicknameAbove(tile, firstY + start, edge)
                    // An unlabelled, flat input field alongside a button resembles a short row.
                    // A photo attachment usually continues below the avatar.
                    if (pointed || nickname != null || end - start >= side * 1.12) {
                        return ChatMessage(tile, nickname, pointed, mirrored)
                    }
                }
            }
            start = end
        }
        return null
    }

    private fun hasBubbleTail(edges: IntArray, bodyEdge: Int, avatarSize: Int): Boolean {
        val tip = edges.indices.minBy { edges[it] }
        val depth = bodyEdge - edges[tip]
        if (depth < maxOf(2.0, avatarSize * 0.06) || depth > avatarSize * 0.23) return false
        val start = (tip downTo 0).firstOrNull { edges[it] >= bodyEdge - 1 } ?: return false
        val end = (tip until edges.size).firstOrNull { edges[it] >= bodyEdge - 1 } ?: return false
        return tip - start >= 2 && end - tip >= 2 && end - start <= avatarSize * 0.48
    }

    private fun nicknameAbove(tile: ChatBox, bodyTop: Int, bodyEdge: Int): ChatBox? {
        val side = tile.width
        val firstY = maxOf(0, tile.top - side / 14)
        val endY = bodyTop - maxOf(1, side / 24)
        if (endY - firstY < side * 0.18) return null
        val firstX = bodyEdge - maxOf(1, side / 12)
        val limit = width - tile.right
        var left = -1
        var right = -1
        var top = endY
        var bottom = firstY
        var count = 0
        for (x in firstX until limit) {
            var hasInk = false
            for (y in firstY until endY) {
                if (!ink(x, y)) continue
                hasInk = true
                count++
                top = minOf(top, y)
                bottom = maxOf(bottom, y)
            }
            if (hasInk) {
                if (left < 0) left = x
                right = x
            } else if ((left < 0 && x - bodyEdge > side * 0.19) || (right >= 0 && x - right > side * 0.35)) {
                break
            }
        }
        if (left < 0 || right == limit - 1 || right - left + 1 < side * 0.09 ||
            bottom - top + 1 !in (side * 0.11).roundToInt()..(side * 0.46).roundToInt()) return null
        val label = ChatBox(left, top, right + 1, bottom + 1)
        return label.takeIf { count < it.width * it.height * 0.85 }
    }
}
