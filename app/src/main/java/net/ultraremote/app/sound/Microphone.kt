package net.ultraremote.app.sound

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import kotlin.concurrent.thread

/** Something that gives the user's voice as Opus packets: one channel at [RATE]. Used for one call. */
interface Microphone {
    /** While true, silence is sent in place of the voice. */
    var off: Boolean

    /** @param onProblem it stopped by itself. Both are called on another thread. */
    fun start(onPacket: (ByteArray) -> Unit, onProblem: () -> Unit)
    fun stop()

    companion object {
        const val RATE = 48_000
    }
}

/** The phone's own, or that of a headset. Needs Android 10, the first with an Opus encoder. */
class PhoneMicrophone : Microphone {
    @Volatile override var off = false
    @Volatile private var stopped = false

    override fun start(onPacket: (ByteArray) -> Unit, onProblem: () -> Unit) {
        thread(name = "microphone", isDaemon = true) {
            try {
                record(onPacket)
            } catch (e: Exception) {
                Log.w(TAG, "microphone stopped", e)
            }
            if (!stopped) onProblem()
        }
    }

    override fun stop() {
        stopped = true
    }

    /** Asked for before the call; without the permission it isn't initialised, which is handled. */
    @SuppressLint("MissingPermission")
    private fun record(onPacket: (ByteArray) -> Unit) {
        val mono = AudioFormat.CHANNEL_IN_MONO
        val pcm = AudioFormat.ENCODING_PCM_16BIT
        val room = maxOf(AudioRecord.getMinBufferSize(Microphone.RATE, mono, pcm), CHUNK * 10)
        // This source removes what the phone's own speaker plays.
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, Microphone.RATE, mono, pcm, room)
        var codec: MediaCodec? = null
        val helpers = listOfNotNull(
            runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(mic.audioSessionId) else null }.getOrNull(),
            runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(mic.audioSessionId) else null }.getOrNull(),
        )
        try {
            check(mic.state == AudioRecord.STATE_INITIALIZED) { "not available" }
            helpers.forEach { runCatching { it.enabled = true } }
            val c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            codec = c
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, Microphone.RATE, 1)
            format.setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK)
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "in use" }

            val voice = ByteArray(CHUNK)
            val info = MediaCodec.BufferInfo()
            var ptsUs = 0L
            while (!stopped) {
                val n = mic.read(voice, 0, CHUNK, AudioRecord.READ_BLOCKING)
                check(n >= 0) { "read error $n" }
                if (off) voice.fill(0)
                val i = c.dequeueInputBuffer(20_000)
                if (i >= 0) {
                    c.getInputBuffer(i)!!.apply { clear(); put(voice, 0, n) }
                    c.queueInputBuffer(i, 0, n, ptsUs, 0)
                    ptsUs += n * 1_000_000L / (Microphone.RATE * 2)
                }
                while (true) {
                    val o = c.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (o < 0) continue
                    val packet = ByteArray(info.size)
                    c.getOutputBuffer(o)!!.apply { position(info.offset); get(packet) }
                    val header = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    c.releaseOutputBuffer(o, false)
                    if (!header && packet.isNotEmpty() && !stopped) onPacket(packet)
                }
            }
        } finally {
            helpers.forEach { it.release() }
            mic.release()
            runCatching { codec?.stop() }
            codec?.release()
        }
    }

    private companion object {
        const val TAG = "UltraRemoteMic"
        const val CHUNK = Microphone.RATE / 50 * 2 // 20 ms
        const val BIT_RATE = 32_000
    }
}
