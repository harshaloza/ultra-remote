package net.ultraremote.app

import net.ultraremote.app.protocol.rustdesk.FrameRateGovernor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameRateGovernorTest {
    private val g = FrameRateGovernor()
    private fun report(n: Int, delay: Int, frames: Int = 30) = repeat(n) { g.onReport(delay, frames) }

    @Test fun a_good_moving_link_climbs_to_30() {
        assertEquals(20, g.fps)
        report(5, 60); assertEquals(25, g.fps)
        report(5, 70); assertEquals(30, g.fps)
        report(50, 60); assertEquals(30, g.fps)
    }

    @Test fun a_still_screen_proves_nothing() {
        report(100, 60, frames = 1)
        assertEquals(20, g.fps)
    }

    @Test fun one_spike_is_ignored_but_lasting_delay_steps_down() {
        report(3, 60)
        assertNull(g.onReport(400, 30)); report(1, 60)
        assertEquals(20, g.fps)
        report(2, 400); assertEquals(15, g.fps)
        report(2, 400); assertEquals("the queue gets time to drain", 15, g.fps)
        report(2, 400); assertEquals(10, g.fps)
        report(20, 400); assertTrue("never below 10", g.fps >= 10)
    }

    @Test fun a_severe_stall_drops_two_steps_at_once() {
        report(2, 60)
        assertEquals(10, g.onReport(1500, 5))
    }

    @Test fun a_distant_but_steady_link_is_not_punished() {
        report(10, 450)
        assertEquals(30, g.fps)
    }

    @Test fun does_not_bounce_on_a_link_that_only_carries_20() {
        var changes = 0
        repeat(300) { if (g.onReport(if (g.fps > 20) 350 else 60, 30) != null) changes++ }
        assertTrue("$changes changes in 300 reports", changes <= 14)
        assertTrue(g.fps >= 20)
    }

    @Test fun no_measurement_yet_is_ignored() = assertNull(g.onReport(0, 30))
}
