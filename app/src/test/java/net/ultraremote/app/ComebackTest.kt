package net.ultraremote.app

import net.ultraremote.app.protocol.rustdesk.Comeback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComebackTest {
    private var now = 1_000L
    private val comeback = Comeback { now }

    private fun triesUntilGivingUp(): Int {
        var tries = 0
        while (true) { now += comeback.nextPause() ?: return tries; tries++ }
    }

    @Test fun nothing_to_come_back_to_before_the_first_login() {
        assertFalse(comeback.underWay)
        assertNull(comeback.nextPause())
    }

    @Test fun the_first_tries_fit_in_the_time_the_pc_remembers_the_session() {
        comeback.signedIn(); now += 60_000; comeback.lost()
        assertTrue(comeback.underWay)
        val waited = List(5) { comeback.nextPause()!! }.sum()
        assertTrue("$waited", waited + Comeback.SILENCE_MS < 30_000)
    }

    @Test fun it_gives_up_after_two_minutes() {
        comeback.signedIn(); now += 60_000; comeback.lost()
        val start = now
        assertTrue(triesUntilGivingUp() > 10)
        assertTrue(now - start in 110_000..120_000)
    }

    @Test fun a_new_loss_after_a_steady_session_gets_the_full_time_again() {
        comeback.signedIn(); now += 60_000; comeback.lost(); triesUntilGivingUp()
        comeback.signedIn(); now += 60_000; comeback.lost()
        assertEquals(300L, comeback.nextPause())
    }

    @Test fun a_session_that_keeps_dropping_at_once_does_not_go_on_forever() {
        comeback.signedIn(); now += 60_000; comeback.lost()
        var rounds = 0
        while (true) {
            now += comeback.nextPause() ?: break
            comeback.signedIn(); now += 500; comeback.lost()
            rounds++
        }
        assertTrue("$rounds", rounds < 40)
    }
}
