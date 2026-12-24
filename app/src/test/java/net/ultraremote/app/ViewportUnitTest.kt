package net.ultraremote.app

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import net.ultraremote.app.ui.remote.Viewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportUnitTest {

    /** Portrait phone area showing a 1920x1080 screen at half size. */
    private fun view(covered: Float = 0f) = Viewport().apply { resize(Size(960f, 2000f), covered, 1920, 1080) }

    private fun assertNear(expected: Offset, actual: Offset) =
        assertTrue("expected $expected, got $actual", (expected - actual).getDistance() < 1f)

    @Test
    fun picture_fits_and_is_centred_at_first() {
        val f = view().frame
        assertEquals(listOf(0f, 730f, 960f, 540f), listOf(f.left, f.top, f.width, f.height))
        assertNear(Offset(960f, 540f), f.toRemote(Offset(480f, 1000f)))
    }

    @Test
    fun zooming_keeps_the_point_under_the_fingers() {
        val v = view()
        val fingers = Offset(300f, 1000f)
        val before = v.frame.toRemote(fingers)
        repeat(4) { v.pinch(fingers, fingers, 1.4f) }
        assertNear(before, v.frame.toRemote(fingers))
        v.pinch(fingers, fingers + Offset(50f, 0f), 1f) // dragging while pinching carries the picture along
        assertNear(before, v.frame.toRemote(fingers + Offset(50f, 0f)))
    }

    @Test
    fun zoom_is_limited_and_never_shows_empty_edges() {
        val v = view()
        v.pinch(Offset(480f, 1000f), Offset(5000f, 5000f), 100f)
        assertEquals(4800f, v.frame.width, 1f)
        assertEquals(0f, v.frame.left, 0f)
        assertEquals(0f, v.frame.top, 0f)
        v.pinch(Offset(480f, 1000f), Offset(480f, 1000f), 0.01f)
        assertEquals(view().frame, v.frame) // pinched all the way out = the original fit
    }

    @Test
    fun revealed_point_becomes_visible_above_the_keyboard() {
        val v = view(covered = 900f)
        v.pinch(Offset.Zero, Offset.Zero, 5f)
        v.reveal(1500f, 1000f)
        val p = v.frame.toPhone(1500f, 1000f)
        assertTrue("$p", p.x in 0f..960f && p.y in 0f..1100f)
    }

    @Test fun an_upright_phone_shows_the_picture_at_the_top_also_with_the_keyboard_open() {
        fun top(area: Float, covered: Float = 0f) = Viewport().apply { resize(Size(960f, area), covered, 1920, 1080, atTop = true) }
        assertEquals(0f, top(2000f).frame.top, 0.01f)
        assertEquals(0f, top(1100f).frame.top, 0.01f)
        val zoomed = top(2000f).apply { pinch(Offset(480f, 270f), Offset(480f, 270f), 3f) }
        assertEquals(0f, zoomed.frame.top, 0.01f) // 1620 high still fits in 2000
        val large = top(1100f).apply { pinch(Offset(480f, 270f), Offset(480f, 270f), 5f) }
        assertEquals(270f - 270f * 5, large.frame.top, 0.5f) // larger than the area: it stays under the fingers
    }
}
