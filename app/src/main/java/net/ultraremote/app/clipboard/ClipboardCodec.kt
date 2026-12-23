package net.ultraremote.app.clipboard

import com.github.luben.zstd.ZstdInputStream
import com.google.protobuf.ByteString
import net.ultraremote.app.proto.Clipboard
import net.ultraremote.app.proto.ClipboardFormat
import net.ultraremote.app.proto.Message
import java.io.ByteArrayOutputStream

/** RustDesk's clipboard messages. Only plain text is exchanged, not pictures or files. */
object ClipboardCodec {

    /** More than any text we would show, and a stop for a tiny message that unpacks to gigabytes. */
    private const val MAX_BYTES = 4 * 1024 * 1024

    fun message(text: String): Message = Message.newBuilder()
        .setClipboard(
            Clipboard.newBuilder().setFormat(ClipboardFormat.Text).setContent(ByteString.copyFromUtf8(text))
        )
        .build()

    /** The plain text in [items], or null when there is none or it is too large. */
    fun text(items: List<Clipboard>): String? {
        val item = items.firstOrNull { it.format == ClipboardFormat.Text } ?: return null
        val bytes = item.content.toByteArray()
        val plain = if (item.compress) unpack(bytes) else bytes.takeIf { it.size <= MAX_BYTES }
        return plain?.toString(Charsets.UTF_8)
    }

    private fun unpack(bytes: ByteArray): ByteArray? = runCatching {
        ZstdInputStream(bytes.inputStream()).use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (out.size() + n > MAX_BYTES) return null
                out.write(chunk, 0, n)
            }
            out.toByteArray()
        }
    }.getOrNull()
}
