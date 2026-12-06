package com.poppinzhang.natsuko.processing

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatLayoutDetectorTest {
    @Test
    fun mixedConversationReturnsOnlyWholeAvatarsAndVisibleNicknamesOnEitherSide() {
        for (dark in listOf(false, true)) {
            val scene = Scene(dark)
            scene.toolbar(14)
            scene.glyphs(178, 81)
            val incoming = scene.message(118, nickname = true)
            val outgoing = scene.message(237, mirrored = true, nickname = true)
            val photo = scene.message(342, mirrored = true, photo = true)
            val noName = scene.message(495)
            scene.toolbar(622)
            assertEquals(setOf(incoming, outgoing, photo, noName), scene.detect().toSet())
        }
    }

    @Test
    fun singleBubbleCanEstablishTheLayoutButUnrelatedTitlesAndFlatListRowsCannot() {
        val chat = Scene()
        chat.glyphs(182, 124) // Centered text near an avatar without a sender label.
        val expected = chat.message(129)
        assertEquals(listOf(expected), chat.detect())

        val list = Scene()
        list.toolbar(17)
        for (y in listOf(115, 250)) {
            list.avatar(y)
            list.glyphs(64, y + 4)
            list.glyphs(65, y + 25)
        }
        list.message(395, photo = true)
        list.message(520, photo = true)
        list.toolbar(650)
        assertEquals(emptyList<ChatIdentity>(), list.detect())
    }

    @Test
    fun croppedEdgeTileAndMessageContentsDoNotBecomeIdentityBoxes() {
        val scene = Scene()
        scene.message(0)
        val expected = scene.message(176)
        scene.message(291, mirrored = true, photo = true)
        val cropped = scene.detect().sortedBy { it.avatar.top }
        assertEquals(listOf(expected.avatar, ChatBox(348, 291, 388, 331)), cropped.map { it.avatar })
        assertEquals(listOf(null, null), cropped.map { it.nickname })
    }

    @Test
    fun excludesFaceLikeControlsOnlyWhenAComposerFollowsRecognizedChatRows() {
        val scene = Scene()
        scene.message(370, mirrored = true, photo = true)
        scene.message(521)
        assertEquals(null, scene.layout().composerTop)
        scene.composer(645)
        assertEquals(645, scene.layout().composerTop)
        val unrelated = Scene()
        unrelated.composer(645)
        assertEquals(null, unrelated.layout().composerTop)
    }

    private class Scene(dark: Boolean = false) {
        val width = 400
        val height = 712
        private val background = if (dark) 0x151515 else 0xededed
        private val bubble = if (dark) 0x383838 else 0xffffff
        private val text = if (dark) 0xcacaca else 0x727272
        private val pixels = IntArray(width * height) { background }

        fun layout() = findChatLayout(width, height, { y, row ->
            pixels.copyInto(row, 0, y * width, (y + 1) * width)
        }, {})

        fun detect() = layout().identities

        private fun fill(box: ChatBox, color: Int, mirrored: Boolean = false) {
            val rect = if (mirrored) box.mirror(width) else box
            for (y in rect.top until rect.bottom) {
                pixels.fill(color, y * width + rect.left, y * width + rect.right)
            }
        }

        fun avatar(y: Int, mirrored: Boolean = false): ChatBox {
            val box = ChatBox(12, y, 52, y + 40)
            // A patterned square with no facial features.
            fill(box, 0x497580, mirrored)
            fill(ChatBox(15, y + 5, 41, y + 16), 0xf1a757, mirrored)
            fill(ChatBox(23, y + 23, 49, y + 37), 0x232849, mirrored)
            return if (mirrored) box.mirror(width) else box
        }

        fun glyphs(x: Int, y: Int, mirrored: Boolean = false): ChatBox {
            // Distinct ink strokes with inter-character gaps, including a space.
            for (dx in listOf(0, 6, 12, 24, 30, 36)) {
                fill(ChatBox(x + dx, y, x + dx + 2, y + 10), text, mirrored)
                fill(ChatBox(x + dx, y + 3, x + dx + 4, y + 5), text, mirrored)
            }
            val box = ChatBox(x, y, x + 40, y + 10)
            return if (mirrored) box.mirror(width) else box
        }

        fun message(y: Int, mirrored: Boolean = false, nickname: Boolean = false, photo: Boolean = false): ChatIdentity {
            val avatar = avatar(y, mirrored)
            val label = if (nickname) glyphs(65, y + 3, mirrored) else null
            val body = if (nickname) y + 20 else y
            if (photo) {
                fill(ChatBox(63, body, 213, body + 101), 0x967c50, mirrored)
                fill(ChatBox(89, body + 6, 188, body + 83), 0x42857a, mirrored)
            } else {
                fill(ChatBox(63, body, 205, body + 42), bubble, mirrored)
                for (dy in -5..5) {
                    fill(ChatBox(57 + kotlin.math.abs(dy), body + 20 + dy, 63, body + 21 + dy), bubble, mirrored)
                }
                glyphs(75, body + 15, mirrored)
            }
            return ChatIdentity(avatar, label)
        }

        fun toolbar(y: Int) {
            // Aligned square control and flat input on the same rails used by real messages.
            fill(ChatBox(12, y, 52, y + 40), 0x55667a)
            fill(ChatBox(63, y + 2, 338, y + 39), bubble)
            glyphs(159, y + 12)
            fill(ChatBox(350, y + 10, 378, y + 30), 0x666666)
        }

        fun composer(y: Int) {
            fill(ChatBox(0, y, width, height), 0xf7f7f7)
            toolbar(y + 5)
        }
    }
}
