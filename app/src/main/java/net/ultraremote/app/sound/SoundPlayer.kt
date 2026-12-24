package net.ultraremote.app.sound

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import net.ultraremote.app.record.Opus
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Plays the PC's sound: 10 ms Opus packets, decoded by Android and written to an [AudioTrack].
 *
 * The host sends nothing while the PC is silent. Every time sound starts again a little silence is
 * played first, so packets that arrive unevenly don't make it crackle.
 */
class SoundPlayer(
    /** Play further behind the PC, to ride out the uneven arrival on mobile data. */
    slowNetwork: Boolean = false,
) {
    private data class Format(val sampleRate: Int, val channels: Int, val call: Boolean)

    private val cushionMs = if (slowNetwork) 200 else 80
    private val packets = SoundQueue()
    @Volatile private var format: Format? = null
    @Volatile private var released = false
    private var worker: Thread? = null

    // Used by the worker thread only.
    private var codec: MediaCodec? = null
    private var track: AudioTrack? = null
    private var starved = true
    private var inCall = false
    private var ptsUs = 0L

    @Synchronized
    fun setFormat(sampleRate: Int, channels: Int) {
        if (released || sampleRate !in 8_000..48_000 || channels !in 1..2) return
        format = Format(sampleRate, channels, call)
        if (worker == null) worker = thread(name = "sound", isDaemon = true) { work() }
    }

    private var call = false

    /** In a call the phone removes from its microphone what is played here, and the volume keys mean the call. */
    @Synchronized
    fun setCall(on: Boolean) {
        call = on
        format = format?.copy(call = on)
    }

    fun submit(packet: ByteArray) {
        if (format != null && packet.isNotEmpty()) packets.add(packet)
    }

    /** Forget what is waiting to be played, for when sound is switched off. */
    fun clear() = packets.clear()

    @Synchronized
    fun release() {
        released = true
        packets.clear()
        worker?.interrupt()
    }

    private fun work() {
        var current: Format? = null
        var failures = 0
        try {
            while (!released && failures < MAX_FAILURES) {
                val packet = packets.poll(cushionMs + 20L)
                if (packet == null) {
                    starved = true // the track has run dry by now
                    continue
                }
                try {
                    if (format != current) {
                        close()
                        current = format
                        inCall = current?.call == true
                        codec = open(current ?: continue)
                    }
                    decode(packet)
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "sound decoder failed", e)
                    failures++
                    close()
                    current = null
                }
            }
        } catch (_: InterruptedException) {
            // released
        } catch (e: Exception) {
            Log.w(TAG, "sound stopped", e) // the picture and control keep working
        } finally {
            close()
        }
    }

    private fun open(f: Format): MediaCodec {
        val media = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, f.sampleRate, f.channels)
        media.setByteBuffer("csd-0", ByteBuffer.wrap(Opus.head(f.sampleRate, f.channels)))
        // Start delay and seek delay: a live stream has neither.
        for (key in listOf("csd-1", "csd-2")) media.setByteBuffer(key, ByteBuffer.wrap(ByteArray(8)))
        val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        try {
            c.configure(media, null, null, 0)
            c.start()
        } catch (e: Exception) {
            c.release()
            throw e
        }
        return c
    }

    private fun decode(packet: ByteArray) {
        val c = codec ?: return
        val i = c.dequeueInputBuffer(10_000)
        if (i >= 0) {
            c.getInputBuffer(i)!!.apply { clear(); put(packet) }
            c.queueInputBuffer(i, 0, packet.size, ptsUs, 0)
            ptsUs += 10_000
        }
        val info = MediaCodec.BufferInfo()
        while (true) {
            val o = c.dequeueOutputBuffer(info, 2_000)
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track?.release()
                track = createTrack(c.outputFormat, inCall)
                starved = true
            } else if (o >= 0) {
                if (info.size > 0) play(c.getOutputBuffer(o)!!.apply { position(info.offset); limit(info.offset + info.size) })
                c.releaseOutputBuffer(o, false)
            } else if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                return
            }
        }
    }

    private fun play(pcm: ByteBuffer) {
        val t = track ?: return
        if (starved) {
            starved = false
            val frames = t.sampleRate * cushionMs / 1000
            val silence = ByteArray(frames * t.channelCount * 2)
            t.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
        }
        t.write(pcm, pcm.remaining(), AudioTrack.WRITE_BLOCKING)
    }

    private fun createTrack(out: MediaFormat, call: Boolean): AudioTrack {
        val rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val mask = if (out.getInteger(MediaFormat.KEY_CHANNEL_COUNT) == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val frameBytes = if (mask == AudioFormat.CHANNEL_OUT_MONO) 2 else 4
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        // Before Android 12 a track only starts once its buffer is full, so there it is just the cushion.
        val bufferMs = if (Build.VERSION.SDK_INT >= 31) cushionMs + 120 else cushionMs
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                    .setContentType(if (call) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(pcm).build())
            .setBufferSizeInBytes(maxOf(rate * bufferMs / 1000 * frameBytes, AudioTrack.getMinBufferSize(rate, mask, pcm)))
            .build()
        if (Build.VERSION.SDK_INT >= 31) t.setStartThresholdInFrames(rate * cushionMs / 1000)
        t.play()
        Log.i(TAG, "playing $rate Hz, ${t.channelCount} channel(s)")
        return t
    }

    private fun close() {
        runCatching { codec?.stop() }
        codec?.release()
        codec = null
        track?.release()
        track = null
        starved = true
    }

    companion object {
        private const val TAG = "UltraRemoteSound"
        private const val MAX_FAILURES = 3
    }
}
