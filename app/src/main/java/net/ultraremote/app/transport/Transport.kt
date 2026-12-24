package net.ultraremote.app.transport

import java.io.Closeable

/**
 * A bidirectional, length-framed byte channel to the peer or relay.
 *
 * The PC program frames every message with its [BytesCodec] header followed by the protobuf body. Both
 * [P2pTransport] and [RelayTransport] implement this identically, so the protocol engine is agnostic
 * to how the bytes actually travel.
 */
interface Transport : Closeable {
    val isConnected: Boolean

    /** Send one already-serialized protobuf message body; the implementation adds the frame header. */
    fun sendFrame(body: ByteArray)

    /** Block until the next full message body is available, or return null on clean EOF. */
    fun receiveFrame(): ByteArray?

    /** Reads that wait longer than this throw SocketTimeoutException; 0 waits forever. */
    fun setReadTimeout(ms: Int)
}

/**
 * Port of the PC program's `BytesCodec` (hbb_common/src/bytes_codec.rs). The first byte's low two bits are
 * (header length − 1); the little-endian header value right-shifted by 2 is the payload length.
 */
object BytesCodec {

    /** Encode the frame header for a payload of [length] bytes. */
    fun encodeHeader(length: Int): ByteArray = when {
        length <= 0x3F -> byteArrayOf((length shl 2).toByte())
        length <= 0x3FFF -> {
            val v = (length shl 2) or 0x1
            byteArrayOf((v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte())
        }
        length <= 0x3FFFFF -> {
            val h = (length shl 2) or 0x2
            byteArrayOf((h and 0xFF).toByte(), ((h ushr 8) and 0xFF).toByte(), ((h ushr 16) and 0xFF).toByte())
        }
        else -> {
            val v = (length shl 2) or 0x3
            byteArrayOf(
                (v and 0xFF).toByte(), ((v ushr 8) and 0xFF).toByte(),
                ((v ushr 16) and 0xFF).toByte(), ((v ushr 24) and 0xFF).toByte(),
            )
        }
    }

    /** Reads a frame header via [readByte]; returns the payload length, or -1 on EOF. */
    inline fun decodeHeader(readByte: () -> Int): Int {
        val b0 = readByte()
        if (b0 < 0) return -1
        val headLen = (b0 and 0x3) + 1
        var n = b0
        if (headLen > 1) { val b = readByte(); if (b < 0) return -1; n = n or (b shl 8) }
        if (headLen > 2) { val b = readByte(); if (b < 0) return -1; n = n or (b shl 16) }
        if (headLen > 3) { val b = readByte(); if (b < 0) return -1; n = n or (b shl 24) }
        return n ushr 2
    }
}
