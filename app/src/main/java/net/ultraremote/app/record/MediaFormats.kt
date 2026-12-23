package net.ultraremote.app.record

import java.nio.ByteBuffer
import java.nio.ByteOrder

object Opus {
    /** Opus always plays at this rate, whatever was recorded. */
    const val RATE = 48_000

    /** The identification header decoders want first (RFC 7845, section 5.1). */
    fun head(sampleRate: Int, channels: Int): ByteArray =
        ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray(Charsets.US_ASCII))
            .put(1) // version
            .put(channels.toByte())
            .putShort(0) // samples to skip at the start
            .putInt(sampleRate)
            .putShort(0) // gain
            .put(0) // plain mono or stereo
            .array()

    /** How long a packet plays, from its first bytes (RFC 6716, section 3.1). 0 when it isn't valid. */
    fun durationUs(packet: ByteArray): Int {
        if (packet.isEmpty()) return 0
        val toc = packet[0].toInt() and 0xFF
        val config = toc shr 3
        val frameUs = when {
            config < 12 -> intArrayOf(10_000, 20_000, 40_000, 60_000)[config and 3]
            config < 16 -> intArrayOf(10_000, 20_000)[config and 1]
            else -> 2_500 shl (config and 3)
        }
        val frames = when (toc and 3) {
            0 -> 1
            1, 2 -> 2
            else -> if (packet.size < 2) 0 else packet[1].toInt() and 0x3F
        }
        return (frameUs * frames).let { if (it <= 120_000) it else 0 }
    }

    const val SILENCE_US = 20_000

    /** A packet with [SILENCE_US] of silence. */
    fun silence(channels: Int): ByteArray = byteArrayOf(if (channels == 1) 0xF8.toByte() else 0xFC.toByte(), 0xFF.toByte(), 0xFE.toByte())
}

object Vp9 {
    /** Width and height from the start of a keyframe, or null for any other frame. */
    fun keyFrameSize(frame: ByteArray): Pair<Int, Int>? {
        if (frame.size < 11) return null
        var at = 0
        fun bits(n: Int): Int {
            var value = 0
            repeat(n) {
                value = (value shl 1) or ((frame[at shr 3].toInt() shr (7 - (at and 7))) and 1)
                at++
            }
            return value
        }
        if (bits(2) != 2) return null
        val profile = bits(1) or (bits(1) shl 1)
        if (profile == 3) bits(1)
        if (bits(1) == 1) return null // shows an earlier frame again
        if (bits(1) == 1) return null // not a keyframe
        bits(2)
        if (bits(24) != 0x498342) return null
        if (profile >= 2) bits(1)
        val rgb = bits(3) == 7
        val fullColour = profile == 1 || profile == 3
        if (!rgb) bits(if (fullColour) 4 else 1) else if (fullColour) bits(1)
        return bits(16) + 1 to bits(16) + 1
    }
}
