package net.ultraremote.app.protocol.pc

import com.github.luben.zstd.ZstdInputStream
import java.io.ByteArrayOutputStream

/** Unpacks what the PC program compresses. [maxBytes] stops a tiny message that unpacks to gigabytes. */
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

    /** For something large whose size is known. Null when [bytes] don't unpack to exactly [size]. */
    fun unpackExactly(bytes: ByteArray, size: Int): ByteArray? = runCatching {
        ZstdInputStream(bytes.inputStream()).use { input ->
            val out = ByteArray(size)
            var at = 0
            while (at < size) {
                val n = input.read(out, at, size - at)
                if (n < 0) return null
                at += n
            }
            out.takeIf { input.read() < 0 }
        }
    }.getOrNull()
}
