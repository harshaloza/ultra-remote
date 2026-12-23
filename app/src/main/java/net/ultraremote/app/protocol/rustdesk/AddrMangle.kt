package net.ultraremote.app.protocol.rustdesk

import java.math.BigInteger
import java.net.InetSocketAddress

/**
 * Port of RustDesk's `AddrMangle` (hbb_common/src/lib.rs). The rendezvous server returns peer and
 * relay socket addresses in this lightly-obfuscated, time-mixed form; we only ever need [decode].
 * Verified line-for-line against the Rust source.
 */
object AddrMangle {

    private val U128_MASK = BigInteger.ONE.shiftLeft(128).subtract(BigInteger.ONE)
    private val U32_MASK = BigInteger.valueOf(0xFFFFFFFFL)
    private val MASK_24 = BigInteger.valueOf(0xFFFFFF)
    private val MASK_16 = BigInteger.valueOf(0xFFFF)

    fun decode(bytes: ByteArray): InetSocketAddress {
        if (bytes.size > 16) {
            require(bytes.size == 18) { "malformed mangled v6 address" }
            val ip = bytes.copyOf(16)
            val port = (bytes[16].toInt() and 0xFF) or ((bytes[17].toInt() and 0xFF) shl 8)
            return InetSocketAddress(java.net.InetAddress.getByAddress(ip), port)
        }

        // u128 from little-endian, zero-padded to 16 bytes.
        val padded = bytes.copyOf(16)
        val number = BigInteger(1, padded.reversedArray()).and(U128_MASK)

        val tm = number.shiftRight(17).and(U32_MASK)
        val ipVal = number.shiftRight(49).subtract(tm).and(U32_MASK)
        val port = number.and(MASK_24).subtract(tm.and(MASK_16)).and(MASK_16).toInt()

        val ipInt = ipVal.toLong()
        val ip = byteArrayOf(
            (ipInt and 0xFF).toByte(),
            ((ipInt ushr 8) and 0xFF).toByte(),
            ((ipInt ushr 16) and 0xFF).toByte(),
            ((ipInt ushr 24) and 0xFF).toByte(),
        )
        return InetSocketAddress(java.net.InetAddress.getByAddress(ip), port)
    }
}
