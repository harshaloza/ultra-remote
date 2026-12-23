package net.ultraremote.app.record

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer

/**
 * Puts VP9 pictures and Opus sound into a WebM file as they are, without encoding anything again.
 *
 * Blocks must come in order of time. Whole clusters are written at once, so when the phone runs out
 * of space [finish] can still leave a file that plays up to there.
 *
 * @param soundChannels 0 for a video without sound.
 */
class WebmWriter(
    private val out: FileOutputStream,
    private val width: Int,
    private val height: Int,
    private val soundChannels: Int,
) : Closeable {
    private class Cue(val timeMs: Long, val position: Long)

    private val cues = mutableListOf<Cue>()
    private val cluster = ByteArrayOutputStream()
    private var clusterStart = -1L
    private var clusterIsKey = false
    /** Everything before this is complete. */
    private var end = 0L

    init {
        val header = header(0.0, 0, UNKNOWN_SIZE)
        out.write(header)
        end = header.size.toLong()
    }

    fun picture(timeMs: Long, data: ByteArray, key: Boolean) {
        if (key || isFull(timeMs)) startCluster(timeMs, key)
        block(VIDEO, timeMs, data, key)
    }

    fun sound(timeMs: Long, packet: ByteArray) {
        if (isFull(timeMs)) startCluster(timeMs, key = false)
        block(SOUND, timeMs, packet, key = true)
    }

    private fun isFull(timeMs: Long) =
        clusterStart < 0 || timeMs - clusterStart > MAX_CLUSTER_MS || cluster.size() > MAX_CLUSTER_BYTES

    private fun startCluster(timeMs: Long, key: Boolean) {
        writeCluster()
        clusterStart = timeMs
        clusterIsKey = key
        cluster.write(uint(0xE7, timeMs))
    }

    private fun block(track: Int, timeMs: Long, data: ByteArray, key: Boolean) {
        cluster.write(bytes(0xA3))
        cluster.write(size(data.size + 4L))
        val offset = (timeMs - clusterStart).toInt()
        cluster.write(byteArrayOf((0x80 or track).toByte(), (offset shr 8).toByte(), offset.toByte(), if (key) 0x80.toByte() else 0))
        cluster.write(data)
    }

    private fun writeCluster() {
        if (clusterStart < 0) return
        val whole = element(0x1F43B675, cluster.toByteArray())
        cluster.reset()
        val start = clusterStart
        clusterStart = -1
        out.write(whole)
        if (clusterIsKey) cues += Cue(start, end - DATA_START)
        end += whole.size
    }

    /** Completes the file. When there is no space left, it still ends with the last whole cluster. */
    fun finish(durationMs: Long) {
        var cuesAt = 0L
        try {
            writeCluster()
            val index = element(0x1C53BB6B, *cues.map {
                element(0xBB, uint(0xB3, it.timeMs), element(0xB7, uint(0xF7, VIDEO.toLong()), uint(0xF1, it.position)))
            }.toTypedArray())
            out.write(index)
            cuesAt = end - DATA_START
            end += index.size
        } catch (_: IOException) {
            out.channel.truncate(end)
        }
        // The header keeps its length, so it can be replaced by one that knows how the file ended.
        val header = ByteBuffer.wrap(header(durationMs.toDouble(), cuesAt, end - DATA_START))
        while (header.hasRemaining()) out.channel.write(header, header.position().toLong())
        out.fd.sync()
    }

    override fun close() = out.close()

    private fun header(durationMs: Double, cuesAt: Long, segmentSize: Long): ByteArray {
        val info = element(
            0x1549A966,
            uint(0x2AD7B1, 1_000_000), // times are in milliseconds
            element(0x4D80, "Ultra Remote".toByteArray()),
            element(0x5741, "Ultra Remote".toByteArray()),
            element(0x4489, ByteBuffer.allocate(8).putDouble(durationMs).array()),
        )
        val video = element(
            0xAE, uint(0xD7, VIDEO.toLong()), uint(0x73C5, VIDEO.toLong()), uint(0x83, 1), uint(0x9C, 0),
            element(0x86, "V_VP9".toByteArray()),
            element(0xE0, uint(0xB0, width.toLong()), uint(0xBA, height.toLong())),
        )
        val sound = if (soundChannels == 0) ByteArray(0) else element(
            0xAE, uint(0xD7, SOUND.toLong()), uint(0x73C5, SOUND.toLong()), uint(0x83, 2), uint(0x9C, 0),
            element(0x86, "A_OPUS".toByteArray()),
            element(0x63A2, Opus.head(Opus.RATE, soundChannels)),
            uint(0x56AA, 0), uint(0x56BB, 80_000_000), // no start delay; 80 ms of sound to settle after a jump
            element(0xE1, element(0xB5, ByteBuffer.allocate(8).putDouble(Opus.RATE.toDouble()).array()), uint(0x9F, soundChannels.toLong())),
        )
        val tracks = element(0x1654AE6B, video, sound)
        fun seek(id: Long, at: Long) = element(0x4DBB, element(0x53AB, bytes(id)), element(0x53AC, long(at)))
        val infoAt = 5L + 3 * seek(0x1549A966, 0).size
        val cuesSeek = seek(0x1C53BB6B, cuesAt)
        val seekHead = element(
            0x114D9B74,
            seek(0x1549A966, infoAt), seek(0x1654AE6B, infoAt + info.size),
            // Without an index, the same room holds an element that means nothing.
            if (cuesAt > 0) cuesSeek else element(0xEC, ByteArray(cuesSeek.size - 2)),
        )
        check(seekHead.size.toLong() == infoAt)
        val start = EBML + bytes(0x18538067) + long(0x0100000000000000L or segmentSize)
        check(start.size.toLong() == DATA_START)
        return start + seekHead + info + tracks
    }

    private companion object {
        const val VIDEO = 1
        const val SOUND = 2
        const val MAX_CLUSTER_MS = 5_000
        const val MAX_CLUSTER_BYTES = 1 shl 20
        const val UNKNOWN_SIZE = 0x00FFFFFFFFFFFFFFL

        fun bytes(id: Long): ByteArray {
            val length = (71 - java.lang.Long.numberOfLeadingZeros(id)) / 8
            return ByteArray(length) { (id shr (8 * (length - 1 - it))).toByte() }
        }

        fun long(value: Long): ByteArray = ByteBuffer.allocate(8).putLong(value).array()

        /** A length in EBML's own notation: the place of the first 1 bit tells how many bytes it has. */
        fun size(n: Long): ByteArray {
            var length = 1
            while (n >= (1L shl (7 * length)) - 1) length++
            val marked = n or (1L shl (7 * length))
            return ByteArray(length) { (marked shr (8 * (length - 1 - it))).toByte() }
        }

        fun element(id: Long, vararg parts: ByteArray): ByteArray {
            val body = ByteArrayOutputStream()
            parts.forEach(body::write)
            return bytes(id) + size(body.size().toLong()) + body.toByteArray()
        }

        fun uint(id: Long, value: Long): ByteArray = element(id, if (value == 0L) byteArrayOf(0) else bytes(value))

        val EBML = element(
            0x1A45DFA3,
            uint(0x4286, 1), uint(0x42F7, 1), uint(0x42F2, 4), uint(0x42F3, 8),
            element(0x4282, "webm".toByteArray()), uint(0x4287, 4), uint(0x4285, 2),
        )
        /** Positions inside the file are counted from here. */
        val DATA_START = EBML.size + 12L
    }
}
