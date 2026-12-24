package net.ultraremote.app

import com.github.luben.zstd.Zstd
import com.google.protobuf.ByteString
import net.ultraremote.app.clipboard.ClipboardCodec
import net.ultraremote.app.clipboard.ClipboardSync
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.proto.Clipboard
import net.ultraremote.app.proto.ClipboardFormat
import net.ultraremote.app.proto.OptionMessage.BoolOption
import net.ultraremote.app.protocol.rustdesk.RustDeskSession
import net.ultraremote.app.sound.SoundPlayer
import net.ultraremote.app.sound.SoundQueue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundAndClipboardTest {

    private fun item(bytes: ByteArray, packed: Boolean, format: ClipboardFormat = ClipboardFormat.Text): Clipboard =
        Clipboard.newBuilder().setFormat(format).setCompress(packed).setContent(ByteString.copyFrom(bytes)).build()

    @Test fun text_survives_the_trip_packed_or_not() {
        val text = "héllo नमस्ते 😀 ".repeat(50)
        assertEquals(text, ClipboardCodec.text(listOf(ClipboardCodec.message(Copied.Text(text)).clipboard)))
        assertEquals(text, ClipboardCodec.text(listOf(item(Zstd.compress(text.toByteArray()), true))))
    }

    @Test fun text_is_found_among_other_formats_and_pictures_are_ignored() {
        val png = item(byteArrayOf(1), false, ClipboardFormat.ImagePng)
        assertEquals("a", ClipboardCodec.text(listOf(png, item("a".toByteArray(), false))))
        assertNull(ClipboardCodec.text(listOf(png)))
    }

    @Test fun damaged_or_exploding_text_is_refused() {
        assertNull(ClipboardCodec.text(listOf(item(byteArrayOf(1, 2, 3, 4, 5), true))))
        val bomb = Zstd.compress(ByteArray(64 * 1024 * 1024))
        assertNull(ClipboardCodec.text(listOf(item(bomb, true))))
    }

    private fun rgba(w: Int, h: Int, bytes: ByteArray, packed: Boolean) =
        item(bytes, packed, ClipboardFormat.ImageRgba).toBuilder().setWidth(w).setHeight(h).build()

    @Test fun a_picture_is_taken_when_there_is_no_text() {
        val pixels = ByteArray(3 * 2 * 4) { it.toByte() }
        val png = item(byteArrayOf(9), false, ClipboardFormat.ImagePng)
        for (packed in listOf(false, true)) {
            val sent = rgba(3, 2, if (packed) Zstd.compress(pixels) else pixels, packed)
            val got = ClipboardCodec.read(listOf(png, sent)) as Copied.Pixels
            assertEquals(3 to 2, got.width to got.height)
            assertArrayEquals(pixels, got.rgba)
            // Cells copied from a spreadsheet come with a picture of themselves.
            assertEquals("a", (ClipboardCodec.read(listOf(sent, item("a".toByteArray(), false))) as Copied.Text).text)
            assertTrue(ClipboardCodec.read(listOf(sent, item(" ".toByteArray(), false))) is Copied.Pixels)
        }
        assertArrayEquals(byteArrayOf(9), (ClipboardCodec.read(listOf(png)) as Copied.Picture).file)
    }

    @Test fun pictures_that_lie_about_their_size_are_refused() {
        val ok = ByteArray(24)
        assertNull(ClipboardCodec.read(listOf(rgba(3, 3, ok, false))))
        assertNull(ClipboardCodec.read(listOf(rgba(3, 3, Zstd.compress(ok), true))))
        assertNull(ClipboardCodec.read(listOf(rgba(3, 1, Zstd.compress(ok), true))))
        assertNull(ClipboardCodec.read(listOf(rgba(-3, -2, ok, false))))
        assertNull(ClipboardCodec.read(listOf(rgba(65536, 65536, ok, false))))
        assertNull(ClipboardCodec.read(listOf(rgba(3, 2, byteArrayOf(1, 2, 3), true))))
    }

    @Test fun a_picture_goes_to_the_pc_as_png() {
        val sent = ClipboardCodec.message(Copied.Picture(byteArrayOf(1, 2))).clipboard
        assertEquals(ClipboardFormat.ImagePng, sent.format)
        assertFalse(sent.compress)
        assertArrayEquals(byteArrayOf(1, 2), sent.content.toByteArray())
    }

    @Test fun the_same_text_crosses_again_after_a_picture() {
        val pc = mutableListOf<String>()
        val sync = ClipboardSync(pc::add) {}
        sync.copiedOnPhone("a"); sync.copiedOnPhone("a")
        sync.pictureCopied()
        sync.copiedOnPhone("a")
        assertEquals(listOf("a", "a"), pc)
    }

    @Test fun copied_text_never_bounces_back() {
        val pc = mutableListOf<String>()
        val phone = mutableListOf<String>()
        val sync = ClipboardSync(pc::add, phone::add)
        sync.copiedOnPc("one\r\ntwo")
        sync.copiedOnPhone("one\ntwo") // Android announcing the text we just put there
        assertEquals(listOf("one\ntwo"), phone)
        assertEquals(emptyList<String>(), pc)
        sync.copiedOnPhone("three")
        sync.copiedOnPc("three")
        assertEquals(listOf("three"), pc)
        assertEquals(1, phone.size)
        sync.copiedOnPc("x".repeat(ClipboardSync.MAX_CHARS + 1))
        assertEquals("too large for Android", 1, phone.size)
    }

    @Test fun events_do_not_print_copied_text() {
        assertFalse(RustDeskSession.Event.Copied(Copied.Text("secret")).toString().contains("secret"))
    }

    @Test fun host_is_told_what_we_want() {
        fun option(o: SessionOptions) =
            RustDeskSession.buildLoginRequest("1", ByteArray(0), "me", "Phone", 1L, options = o).option
        assertEquals(BoolOption.Yes, option(SessionOptions()).disableAudio)
        assertEquals(BoolOption.Yes, option(SessionOptions()).disableClipboard)
        assertEquals(BoolOption.No, option(SessionOptions(sound = true, shareClipboard = true)).disableAudio)
        assertEquals(BoolOption.No, option(SessionOptions(sound = true, shareClipboard = true)).disableClipboard)
    }

    @Test fun a_burst_of_sound_is_cut_to_the_newest() {
        val q = SoundQueue(max = 40, keep = 10)
        repeat(41) { q.add(byteArrayOf(it.toByte())) }
        assertEquals(10, q.size)
        assertEquals(31, q.poll(0)!![0].toInt())
    }

    @Test fun opus_header_has_the_standard_layout() {
        val h = net.ultraremote.app.record.Opus.head(48_000, 2)
        assertEquals(19, h.size)
        assertEquals("OpusHead", String(h, 0, 8))
        assertEquals(listOf(1, 2, 0, 0, 0x80, 0xBB, 0, 0, 0, 0, 0), h.drop(8).map { it.toInt() and 0xFF })
    }
}
