package net.ultraremote.app.record

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.ultraremote.app.files.SaveTarget
import java.io.FileOutputStream
import java.util.PriorityQueue
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** @param since when the first picture was recorded, on the recorder's clock; null while waiting for it. */
data class RecordingState(val active: Boolean = false, val since: Long? = null)

/** @param problem why it stopped by itself, or null when it was asked to. */
class RecordingEnd(val files: List<SaveTarget>, val problem: String?)

/**
 * Records the PC's picture and sound the way they arrive, whether or not they are shown and played.
 *
 * Neither carries a time that fits the other, so both get the time they arrived. Files are written
 * on a thread of its own, which also completes the last one after the session has ended.
 */
class ScreenRecorder(
    private val clock: () -> Long,
    private val worker: Executor = ThreadPoolExecutor(1, 1, 5, TimeUnit.SECONDS, LinkedBlockingQueue()) { Thread(it, "recorder") }
        .apply { allowCoreThreadTimeOut(true) },
) {
    private val _state = MutableStateFlow(RecordingState())
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    @Volatile private var current: Recording? = null

    val active get() = current != null
    val waiting get() = _state.value.run { active && since == null }

    /**
     * @param soundChannels 0 when the PC doesn't share its sound.
     * @param newFile gives the next file, or null when there can't be another one.
     */
    @Synchronized
    fun start(soundChannels: Int, newFile: () -> SaveTarget?, onEnd: (RecordingEnd) -> Unit) {
        if (active) return
        current = Recording(soundChannels, newFile, onEnd)
        _state.value = RecordingState(active = true)
    }

    fun picture(data: ByteArray, key: Boolean) {
        val r = current ?: return
        val now = clock()
        run(r, data.size) { r.picture(now, data, key) }
    }

    fun sound(packet: ByteArray) {
        val r = current ?: return
        val now = clock()
        run(r, packet.size) { r.sound(now, packet) }
    }

    /** The recording is complete once its `onEnd` is called. */
    fun stop(problem: String? = null) {
        current?.let { end(it, problem) }
    }

    private fun end(r: Recording, problem: String?) {
        synchronized(this) {
            if (current !== r) return
            current = null
            _state.value = RecordingState()
        }
        val now = clock()
        worker.execute { r.end(now, problem) }
    }

    private val waitingBytes = AtomicLong()

    private fun run(r: Recording, bytes: Int, work: () -> Unit) {
        if (waitingBytes.addAndGet(bytes.toLong()) > MAX_WAITING) {
            waitingBytes.addAndGet(-bytes.toLong())
            return end(r, "this phone's storage is too slow")
        }
        worker.execute {
            waitingBytes.addAndGet(-bytes.toLong())
            if (r.ended) return@execute
            try {
                work()
            } catch (e: Exception) {
                end(r, e.message ?: "can't save on this phone")
            }
        }
    }

    /** Used by the worker only. */
    private inner class Recording(
        private val soundChannels: Int,
        private val newFile: () -> SaveTarget?,
        private val onEnd: (RecordingEnd) -> Unit,
    ) {
        private val done = mutableListOf<SaveTarget>()
        private var target: SaveTarget? = null
        private var writer: WebmWriter? = null
        private var timeline: Timeline? = null
        private var size: Pair<Int, Int>? = null
        private var startedAt = 0L
        var ended = false
            private set

        fun picture(now: Long, data: ByteArray, key: Boolean) {
            val newSize = if (key) Vp9.keyFrameSize(data) else null
            // One file has one size, and can only begin with a whole picture.
            if (newSize != null && newSize != size) {
                closeFile(now)
                val next = checkNotNull(newFile()) { "the PC's screen changed size" }
                target = next
                val file = WebmWriter(next.open() as FileOutputStream, newSize.first, newSize.second, soundChannels)
                writer = file
                timeline = Timeline(file, soundChannels)
                size = newSize
                startedAt = now
                if (done.isEmpty()) synchronized(this@ScreenRecorder) {
                    if (current === this) _state.value = RecordingState(active = true, since = now)
                }
            }
            timeline?.picture(now - startedAt, data, key)
        }

        fun sound(now: Long, packet: ByteArray) {
            if (soundChannels > 0) timeline?.sound(now - startedAt, packet)
        }

        private fun closeFile(now: Long) {
            val file = writer ?: return target.let { t -> target = null; runCatching { t?.discard() }; Unit }
            val saved = checkNotNull(target)
            writer = null
            target = null
            size = null
            try {
                val length = now - startedAt
                runCatching { timeline?.finish(length) } // out of space: what is written stays
                file.finish(length)
                file.close()
                saved.keep()
                done += saved
                timeline = null
            } catch (e: Exception) {
                timeline = null
                runCatching { file.close() }
                runCatching { saved.discard() }
                throw e
            }
        }

        fun end(now: Long, problem: String?) {
            ended = true
            val failure = runCatching { closeFile(now) }.exceptionOrNull()
            onEnd(RecordingEnd(done, problem ?: failure?.let { it.message ?: "can't save on this phone" }))
        }
    }

    private companion object {
        const val MAX_WAITING = 32L shl 20
    }
}

/**
 * Puts pictures and sound on one time line and hands them on in order.
 *
 * The PC sends nothing while it is silent, but some players skip ahead over a hole in the sound, so
 * holes are filled with silence. After a network hiccup sound comes in a burst; what would leave it
 * behind the picture is dropped, as it is in [net.ultraremote.app.sound.SoundQueue].
 */
class Timeline(private val out: WebmWriter, private val soundChannels: Int) {
    private class Item(val timeUs: Long, val order: Long, val data: ByteArray, val picture: Boolean, val key: Boolean)

    private val waiting = PriorityQueue<Item>(compareBy<Item> { it.timeUs / 1000 }.thenBy { it.order })
    private var order = 0L
    private var soundEndUs = 0L
    private var lastPictureMs = -1L

    fun picture(nowMs: Long, data: ByteArray, key: Boolean) {
        lastPictureMs = maxOf(lastPictureMs + 1, nowMs)
        add(lastPictureMs * 1000, data, picture = true, key)
        write(nowMs)
    }

    fun sound(nowMs: Long, packet: ByteArray) {
        val length = Opus.durationUs(packet)
        val nowUs = nowMs * 1000
        if (length == 0 || soundEndUs > nowUs + MAX_AHEAD_US) return
        if (soundEndUs < nowUs - MAX_BEHIND_US) fillTo(nowUs)
        add(soundEndUs, packet, picture = false, key = true)
        soundEndUs += length
        write(nowMs)
    }

    fun finish(lengthMs: Long) {
        fillTo(lengthMs * 1000)
        write(Long.MAX_VALUE / 2000)
    }

    private fun fillTo(us: Long) {
        if (soundChannels == 0) return
        while (soundEndUs + Opus.SILENCE_US <= us) {
            add(soundEndUs, Opus.silence(soundChannels), picture = false, key = true)
            soundEndUs += Opus.SILENCE_US
        }
    }

    private fun add(timeUs: Long, data: ByteArray, picture: Boolean, key: Boolean) {
        waiting += Item(timeUs, order++, data, picture, key)
    }

    /** Writes everything that nothing can come before any more. */
    private fun write(nowMs: Long) {
        val untilMs = nowMs - DELAY_MS
        if (nowMs < Long.MAX_VALUE / 2000) fillTo(untilMs * 1000)
        while (true) {
            val next = waiting.peek() ?: return
            if (next.timeUs / 1000 > untilMs) return
            waiting.poll()
            if (next.picture) out.picture(next.timeUs / 1000, next.data, next.key) else out.sound(next.timeUs / 1000, next.data)
        }
    }

    private companion object {
        const val DELAY_MS = 500L
        const val MAX_BEHIND_US = 150_000L
        const val MAX_AHEAD_US = 300_000L
    }
}
