package net.ultraremote.app

import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.record.Opus
import net.ultraremote.app.record.RecordingEnd
import net.ultraremote.app.record.ScreenRecorder
import net.ultraremote.app.record.Vp9
import net.ultraremote.app.ui.remote.recordingNews
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

class RecordingTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_000L
    private val made = mutableListOf<Target>()
    private var end: RecordingEnd? = null
    private val recorder = ScreenRecorder({ now }, { it.run() })

    private open inner class Target(val file: File = tmp.newFile()) : SaveTarget {
        var kept = false
        var discarded = false
        override fun open(from: Long): FileOutputStream = FileOutputStream(file)
        override fun keep() { kept = true }
        override fun discard() { discarded = true }
    }

    private fun start(channels: Int = 2, files: Int = 9) =
        recorder.start(channels, { if (made.size < files) Target().also(made::add) else null }) { end = it }

    /** The start of a real keyframe header (profile 0), followed by something recognisable. */
    private fun key(w: Int, h: Int, mark: Int = 0): ByteArray {
        val bits = "10" + "00" + "0" + "0" + "1" + "0" + "010010011000001101000010" + "010" + "0" +
            (w - 1).toString(2).padStart(16, '0') + (h - 1).toString(2).padStart(16, '0')
        return bits.padEnd(80, '0').chunked(8).map { it.toInt(2).toByte() }.toByteArray() + byteArrayOf(0, 0, mark.toByte())
    }
    private fun inter(mark: Int) = byteArrayOf(0x86.toByte(), mark.toByte()) + ByteArray(20)
    private fun ms10(mark: Int) = byteArrayOf(0xF4.toByte(), mark.toByte(), 1) // CELT, 10 ms, stereo

    // ---- a small reader for what was written ----
    private class Block(val track: Int, val time: Long, val key: Boolean, val data: ByteArray)
    private class Movie(val blocks: List<Block>, val duration: Double, val size: Pair<Int, Int>, val cues: List<Pair<Long, Long>>, val tracks: Int, val clusterAt: Set<Long>)

    private fun read(file: File): Movie {
        val b = file.readBytes()
        fun num(at: Int, n: Int) = (0 until n).fold(0L) { v, i -> (v shl 8) or (b[at + i].toLong() and 0xFF) }
        val blocks = mutableListOf<Block>(); val cues = mutableListOf<Pair<Long, Long>>(); val clusters = mutableSetOf<Long>()
        var duration = 0.0; var w = 0; var h = 0; var tracks = 0; var data = 0; var time = 0L; var cueTime = 0L
        val holders = setOf(0x18538067L, 0x1549A966L, 0x1654AE6BL, 0xAEL, 0xE0L, 0x1F43B675L, 0x1C53BB6BL, 0xBBL, 0xB7L)
        fun walk(from: Int, to: Int) {
            var at = from
            while (at < to) {
                val start = at
                val idLen = Integer.numberOfLeadingZeros(b[at].toInt() and 0xFF) - 23
                val id = num(at, idLen); at += idLen
                val len = Integer.numberOfLeadingZeros(b[at].toInt() and 0xFF) - 23
                val size = (num(at, len) and ((1L shl (7 * len)) - 1)).toInt(); at += len
                assertTrue("element ${id.toString(16)} runs past its parent", at + size <= to)
                if (id == 0x18538067L) data = at
                if (id == 0x1F43B675L) clusters += (start - data).toLong()
                when (id) {
                    0x4489L -> duration = Double.fromBits(num(at, 8))
                    0xD7L -> tracks++
                    0xB0L -> w = num(at, size).toInt()
                    0xBAL -> h = num(at, size).toInt()
                    0xE7L -> time = num(at, size)
                    0xB3L -> cueTime = num(at, size)
                    0xF1L -> cues += cueTime to num(at, size)
                    0xA3L -> blocks += Block(b[at].toInt() and 0x7F, time + num(at + 1, 2).toShort(), b[at + 3].toInt() < 0, b.copyOfRange(at + 4, at + size))
                    in holders -> walk(at, at + size)
                }
                at += size
            }
            assertEquals(to, at)
        }
        walk(0, b.size)
        return Movie(blocks, duration, w to h, cues, tracks, clusters)
    }

    @Test fun a_recording_holds_every_picture_and_sound_in_order() {
        start()
        recorder.picture(inter(9), false) // before the first whole picture there is nothing to build on
        recorder.sound(ms10(9))
        assertTrue(recorder.waiting)
        repeat(300) { i ->
            now = 5_000L + i * 40
            if (i % 100 == 0) recorder.picture(key(1920, 1080, i % 50), true) else recorder.picture(inter(i), false)
            repeat(4) { recorder.sound(ms10(it)) }
        }
        assertEquals(5_000L, recorder.state.value.since)
        now = 5_000L + 300 * 40
        recorder.stop()

        assertTrue(made.single().kept)
        assertNull(end!!.problem)
        assertFalse(recorder.active)
        val m = read(made.single().file)
        assertEquals(1920 to 1080, m.size)
        assertEquals(12_000.0, m.duration, 0.0)
        val pictures = m.blocks.filter { it.track == 1 }
        assertEquals((0L until 300).map { it * 40 }, pictures.map { it.time })
        assertArrayEquals(inter(42), pictures[42].data)
        assertEquals(1200, m.blocks.count { it.track == 2 && it.data[0] == 0xF4.toByte() })
        assertEquals(m.blocks.map { it.time }, m.blocks.map { it.time }.sorted())
        assertEquals(listOf(0L, 4_000L, 8_000L), m.cues.map { it.first })
        assertTrue(m.cues.all { it.second in m.clusterAt })
    }

    @Test fun silence_on_the_pc_leaves_no_hole_in_the_sound() {
        start()
        recorder.picture(key(800, 600), true)
        now += 60_000 // a still, silent screen
        recorder.picture(inter(1), false)
        repeat(10) { recorder.sound(ms10(it)); now += 10 }
        now += 3_000
        recorder.stop()
        var expected = 0L
        for (s in read(made.single().file).blocks.filter { it.track == 2 }) {
            assertTrue("hole at $expected", s.time - expected <= 20)
            expected = s.time + Opus.durationUs(s.data) / 1000
        }
        assertTrue(expected >= 63_000)
    }

    @Test fun a_burst_after_a_hiccup_does_not_push_the_sound_behind() {
        start()
        recorder.picture(key(800, 600), true)
        now += 2_000
        repeat(200) { recorder.sound(ms10(it)) }
        recorder.picture(inter(1), false)
        now += 500
        recorder.stop()
        val last = read(made.single().file).blocks.last { it.track == 2 && it.data[0] == 0xF4.toByte() }
        assertTrue("sound at ${last.time}", last.time in 2_000..2_320)
    }

    @Test fun another_screen_size_starts_another_file() {
        start()
        recorder.picture(key(1920, 1080), true); now += 100
        recorder.picture(key(1920, 1080), true); now += 100
        recorder.picture(key(1280, 720), true); now += 100
        recorder.stop()
        assertEquals(listOf(1920 to 1080, 1280 to 720), made.map { read(it.file).size })
        assertEquals("Recording saved as 2 videos, because the PC's screen changed size", recordingNews(end!!).text)
    }

    @Test fun without_a_second_file_it_stops_and_keeps_the_first() {
        start(files = 1)
        recorder.picture(key(1920, 1080), true); now += 100
        recorder.picture(key(1280, 720), true)
        assertFalse(recorder.active)
        assertTrue(made.single().kept)
        assertEquals("Recording stopped: the PC's screen changed size. What was recorded is saved.", recordingNews(end!!).text)
    }

    @Test fun nothing_to_record_leaves_no_file() {
        start(); now += 500; recorder.stop()
        assertTrue(made.isEmpty())
        assertEquals("Nothing was recorded", recordingNews(end!!).text)
        start(); assertTrue("it can start again", recorder.active)
    }

    @Test fun a_full_phone_keeps_what_fits() {
        class Full(file: File) : FileOutputStream(file) {
            private var room = 3_000_000
            override fun write(b: ByteArray) {
                if (b.size > room) { super.write(b, 0, room); room = 0; throw IOException("No space left on device") }
                room -= b.size; super.write(b)
            }
        }
        val target = object : Target() { override fun open(from: Long) = Full(file) }
        recorder.start(2, { target }) { end = it }
        var i = 0
        while (recorder.active && i < 500) {
            recorder.picture(if (i % 30 == 0) key(1920, 1080) + ByteArray(90_000) else inter(i) + ByteArray(30_000), i % 30 == 0)
            i++; now += 33
        }
        assertTrue(target.kept)
        assertEquals("Recording stopped: No space left on device. What was recorded is saved.", recordingNews(end!!).text)
        val m = read(target.file) // still a whole file
        assertTrue(m.blocks.count { it.track == 1 } in 50..i)
        assertTrue(m.cues.isEmpty())
    }

    @Test fun a_pc_without_sound_gives_a_video_without_a_sound_track() {
        start(channels = 0)
        recorder.picture(key(800, 600), true); recorder.sound(ms10(1)); now += 1_000
        recorder.stop()
        assertEquals(1, read(made.single().file).tracks)
    }

    @Test fun formats_are_read_correctly() {
        assertEquals(2560 to 1440, Vp9.keyFrameSize(key(2560, 1440)))
        assertNull(Vp9.keyFrameSize(inter(1)))
        assertNull(Vp9.keyFrameSize(ByteArray(3)))
        assertEquals(10_000, Opus.durationUs(ms10(0)))
        assertEquals(20_000, Opus.durationUs(Opus.silence(2)))
        assertEquals(20_000, Opus.durationUs(Opus.silence(1)))
        assertEquals(0, Opus.durationUs(ByteArray(0)))
    }

    /** Real VP9 and Opus from outside, muxed for another program to check. Runs only when asked to. */
    @Test fun real_media() {
        val dump = System.getenv("RECORDING_IN")?.let(::File) ?: return
        val to = Target(File(System.getenv("RECORDING_OUT")!!))
        recorder.start(2, { to }) { end = it }
        DataInputStream(dump.inputStream().buffered()).use { d ->
            while (true) {
                val kind = d.read(); if (kind < 0) break
                now = d.readLong()
                val data = ByteArray(d.readInt()).also(d::readFully)
                if (kind == 2) recorder.sound(data) else recorder.picture(data, kind == 1)
            }
        }
        recorder.stop()
        assertTrue(to.kept)
    }
}
