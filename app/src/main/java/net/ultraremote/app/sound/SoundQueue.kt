package net.ultraremote.app.sound

import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit

/**
 * Sound packets waiting to be played. After a network hiccup they arrive in one burst; playing them
 * all would leave the sound behind the picture for good, so the oldest are dropped instead.
 */
class SoundQueue(private val max: Int = 40, private val keep: Int = 10) {
    private val packets = LinkedBlockingDeque<ByteArray>()

    fun add(packet: ByteArray) {
        packets.add(packet)
        if (packets.size > max) while (packets.size > keep) packets.poll()
    }

    /** The next packet, or null when none came within [waitMs]. */
    fun poll(waitMs: Long): ByteArray? = packets.poll(waitMs, TimeUnit.MILLISECONDS)

    fun clear() = packets.clear()

    val size get() = packets.size
}
