package net.ultraremote.app.protocol.rustdesk

import com.github.luben.zstd.ZstdInputStream
import java.io.ByteArrayOutputStream

/** Unpacks what RustDesk compresses. [maxBytes] stops a tiny message that unpacks to gigabytes. */
object Zstd {
    /** The unpacked bytes, or null when [bytes] are damaged or too large. */
    fun unpack(bytes: ByteArray, maxBytes: Int): ByteArray? = runCatching {
        ZstdInputStream(bytes.inputStream()).use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                if (out.size() + n > maxBytes) return null
                out.write(chunk, 0, n)
            }
            out.toByteArray()
        }
    }.getOrNull()
}
