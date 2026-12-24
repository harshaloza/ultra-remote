package net.ultraremote.app.clipboard

import com.google.protobuf.ByteString
import net.ultraremote.app.proto.Clipboard
import net.ultraremote.app.proto.ClipboardFormat
import net.ultraremote.app.proto.Message
import net.ultraremote.app.protocol.rustdesk.Zstd

/** RustDesk's clipboard messages. Plain text and pictures are exchanged, not files or text styles. */
object ClipboardCodec {

    /** More than any text we would show, and a stop for a tiny message that unpacks to gigabytes. */
    private const val MAX_BYTES = 4 * 1024 * 1024
    private const val MAX_PICTURE_FILE = 32 * 1024 * 1024
    /** A 5K screen fits. Every pixel takes 4 bytes of the phone's memory, twice. */
    private const val MAX_PIXELS = 16_000_000L

    fun message(copied: Copied): Message = Message.newBuilder().setClipboard(
        when (copied) {
            is Copied.Text -> Clipboard.newBuilder().setFormat(ClipboardFormat.Text).setContent(ByteString.copyFromUtf8(copied.text))
            is Copied.Picture -> Clipboard.newBuilder().setFormat(ClipboardFormat.ImagePng).setContent(ByteString.copyFrom(copied.file))
            is Copied.Pixels -> Clipboard.newBuilder().setFormat(ClipboardFormat.ImageRgba)
                .setWidth(copied.width).setHeight(copied.height).setContent(ByteString.copyFrom(copied.rgba))
        }
    ).build()

    /** What the PC's user most likely means to paste. Cells and formatted text come with a picture of themselves, so text goes first. */
    fun read(items: List<Clipboard>): Copied? =
        text(items)?.takeIf { it.isNotBlank() }?.let(Copied::Text) ?: pixels(items) ?: pictureFile(items)

    /** The plain text in [items], or null when there is none or it is too large. */
    fun text(items: List<Clipboard>): String? {
        val item = items.firstOrNull { it.format == ClipboardFormat.Text } ?: return null
        return bytes(item, MAX_BYTES)?.toString(Charsets.UTF_8)
    }

    private fun pixels(items: List<Clipboard>): Copied.Pixels? {
        val item = items.firstOrNull { it.format == ClipboardFormat.ImageRgba } ?: return null
        val count = item.width.toLong() * item.height
        if (item.width <= 0 || item.height <= 0 || count > MAX_PIXELS) return null
        val size = count.toInt() * 4
        val rgba = if (item.compress) Zstd.unpackExactly(item.content.toByteArray(), size) else item.content.toByteArray()
        return rgba?.takeIf { it.size == size }?.let { Copied.Pixels(item.width, item.height, it) }
    }

    private fun pictureFile(items: List<Clipboard>): Copied.Picture? {
        val item = items.firstOrNull { it.format == ClipboardFormat.ImagePng } ?: return null
        return bytes(item, MAX_PICTURE_FILE)?.takeIf { it.isNotEmpty() }?.let(Copied::Picture)
    }

    private fun bytes(item: Clipboard, max: Int): ByteArray? {
        val bytes = item.content.toByteArray()
        return if (item.compress) Zstd.unpack(bytes, max) else bytes.takeIf { it.size <= max }
    }
}
