package net.ultraremote.app.screen

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.Surface

/**
 * Decodes the remote VP9 stream straight onto a [Surface] with MediaCodec.
 *
 * Runs in asynchronous mode so the last frame is shown even when the remote screen goes still and
 * no further input arrives. All state is guarded by [lock]: frames come from the session thread,
 * the surface from the UI thread, and codec callbacks from [thread].
 *
 * @param requestKeyFrame asks the host for a fresh keyframe; may be called on any thread.
 * @param onVideoSize     reports the real picture size once the first frame has been shown.
 */
class VideoRenderer(
    private val requestKeyFrame: () -> Unit,
    private val onVideoSize: (width: Int, height: Int) -> Unit,
) {
    private class Frame(val data: ByteArray, val key: Boolean)

    private val lock = Any()
    private val thread = HandlerThread("video-decoder").apply { start() }
    private val handler = Handler(thread.looper)

    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private val pending = ArrayDeque<Frame>()
    private val freeInputs = ArrayDeque<Int>()
    private var width = 0
    private var height = 0
    private var lastKeyRequest = 0L
    private var shown = 0
    private var windowStart = 0L
    private var released = false

    /** Attach or detach the output. On detach the codec is gone before this returns. */
    fun setSurface(newSurface: Surface?) {
        synchronized(lock) {
            if (released || surface === newSurface) return
            stopCodec()
            surface = newSurface
            if (newSurface != null) askForKeyFrame()
        }
    }

    fun submit(data: ByteArray, key: Boolean, frameWidth: Int, frameHeight: Int) {
        synchronized(lock) {
            val target = surface ?: return
            if (released) return
            if (codec == null) {
                // A decoder can only start on a keyframe.
                if (!key) { askForKeyFrame(); return }
                if (!startCodec(target, frameWidth, frameHeight)) return
            }
            if (key) pending.clear() // a keyframe makes older queued frames irrelevant
            if (pending.size >= MAX_PENDING) {
                Log.w(TAG, "decoder is behind; restarting from a keyframe")
                stopCodec(); askForKeyFrame(); return
            }
            pending.addLast(Frame(data, key))
            feed()
        }
    }

    /** The host is about to send a different picture: start over from its first keyframe. */
    fun restart() {
        synchronized(lock) {
            if (released || codec == null) return
            stopCodec()
            askForKeyFrame()
        }
    }

    /** Copies the picture on screen in its own size, however it is zoomed. Gives null when there is none. */
    fun screenshot(onDone: (Bitmap?) -> Unit) {
        synchronized(lock) {
            val from = surface
            if (from == null || shown == 0 || width == 0) return onDone(null)
            val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                PixelCopy.request(from, picture, { onDone(if (it == PixelCopy.SUCCESS) picture else null) }, handler)
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "no picture to copy", e)
                onDone(null)
            }
        }
    }

    fun release() {
        synchronized(lock) {
            if (released) return
            released = true
            stopCodec()
            surface = null
        }
        thread.quitSafely()
    }

    private fun startCodec(target: Surface, w: Int, h: Int): Boolean {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_VP9, w, h)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(w * h, 1 shl 20))
        if (Build.VERSION.SDK_INT >= 30) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        var c: MediaCodec? = null
        return try {
            c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_VP9)
            c.setCallback(callback, handler)
            c.configure(format, target, null, 0)
            codec = c
            c.start()
            Log.i(TAG, "started ${c.name} for ${w}x$h")
            true
        } catch (e: Exception) {
            Log.e(TAG, "cannot start VP9 decoder", e)
            codec = null
            runCatching { c?.release() }
            false
        }
    }

    private fun stopCodec() {
        val c = codec ?: return
        codec = null
        pending.clear(); freeInputs.clear()
        width = 0; height = 0; shown = 0
        runCatching { c.stop() }
        runCatching { c.release() }
    }

    private fun askForKeyFrame() {
        val now = SystemClock.elapsedRealtime()
        if (lastKeyRequest != 0L && now - lastKeyRequest < KEY_REQUEST_INTERVAL_MS) return
        lastKeyRequest = now
        requestKeyFrame()
    }

    private fun feed() {
        val c = codec ?: return
        while (pending.isNotEmpty() && freeInputs.isNotEmpty()) {
            val frame = pending.removeFirst()
            val index = freeInputs.removeFirst()
            try {
                val buffer = c.getInputBuffer(index) ?: error("no input buffer")
                check(buffer.capacity() >= frame.data.size) { "frame of ${frame.data.size} bytes too large" }
                buffer.clear()
                buffer.put(frame.data)
                val flags = if (frame.key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                c.queueInputBuffer(index, 0, frame.data.size, SystemClock.elapsedRealtimeNanos() / 1000, flags)
            } catch (e: Exception) {
                fail(e); return
            }
        }
    }

    private fun fail(e: Exception) {
        Log.e(TAG, "decoder error; restarting from a keyframe", e)
        stopCodec()
        askForKeyFrame()
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) = synchronized(lock) {
            if (c !== codec) return
            freeInputs.addLast(index)
            feed()
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            var size: Pair<Int, Int>? = null
            synchronized(lock) {
                if (c !== codec) return
                try { c.releaseOutputBuffer(index, info.size > 0) } catch (e: Exception) { fail(e); return }
                if (shown++ == 0) {
                    windowStart = SystemClock.elapsedRealtime()
                    Log.i(TAG, "first frame shown, ${width}x$height")
                    if (width > 0) size = width to height
                } else if (shown % 100 == 0) {
                    val now = SystemClock.elapsedRealtime()
                    Log.i(TAG, "$shown frames shown, last 100 at ${100_000 / maxOf(1, now - windowStart)} fps")
                    windowStart = now
                }
            }
            size?.let { onVideoSize(it.first, it.second) }
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            val w: Int; val h: Int; val announce: Boolean
            synchronized(lock) {
                if (c !== codec) return
                val cropped = format.containsKey("crop-right") && format.containsKey("crop-bottom")
                w = if (cropped) format.getInteger("crop-right") - format.getInteger("crop-left") + 1
                    else format.getInteger(MediaFormat.KEY_WIDTH)
                h = if (cropped) format.getInteger("crop-bottom") - format.getInteger("crop-top") + 1
                    else format.getInteger(MediaFormat.KEY_HEIGHT)
                width = w; height = h
                announce = shown > 0 // resolution changed mid-session
            }
            if (announce) onVideoSize(w, h)
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) = synchronized(lock) {
            if (c === codec) fail(e)
        }
    }

    private companion object {
        const val TAG = "UltraRemoteVideo"
        const val MAX_PENDING = 30
        const val KEY_REQUEST_INTERVAL_MS = 1_000L
    }
}
