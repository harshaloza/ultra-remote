package net.ultraremote.app

import net.ultraremote.app.proto.BackNotification.PrivacyModeState
import net.ultraremote.app.proto.Features
import net.ultraremote.app.proto.PeerInfo
import net.ultraremote.app.protocol.rustdesk.PrivacyScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyScreenTest {
    private fun pc(additions: String, can: Boolean = true) =
        PeerInfo.newBuilder().setFeatures(Features.newBuilder().setPrivacyMode(can)).setPlatformAdditions(additions).build()

    @Test fun only_a_cover_is_used_never_switching_screens_off() {
        val cover = """["privacy_mode_impl_exclude_from_capture","privacy_mode_impl_mag_tip"]"""
        val pretend = """["privacy_mode_impl_virtual_display","privacy_mode_impl_virtual_display_tip"]"""
        fun list(vararg s: String) = """{"is_installed":true,"supported_privacy_mode_impl":[${s.joinToString(",")}]}"""
        assertEquals("privacy_mode_impl_exclude_from_capture", PrivacyScreen.keyFor(pc(list(cover, pretend))))
        assertEquals("privacy_mode_impl_mag", PrivacyScreen.keyFor(pc(list("""["privacy_mode_impl_mag","privacy_mode_impl_mag_tip"]"""))))
        assertNull(PrivacyScreen.keyFor(pc(list(pretend))))
        assertNull(PrivacyScreen.keyFor(pc("")))
        assertNull(PrivacyScreen.keyFor(pc(list(cover), can = false)))
    }

    @Test fun only_success_counts_as_covered() {
        val on = PrivacyModeState.values().filter { it != PrivacyModeState.UNRECOGNIZED && PrivacyScreen.news(it, "")?.on == true }
        assertEquals(listOf(PrivacyModeState.PrvOnSucceeded), on)
        assertNull("still covered", PrivacyScreen.news(PrivacyModeState.PrvOffFailed, "")!!.on)
        assertTrue(PrivacyScreen.news(PrivacyModeState.PrvOnFailed, "error 5.")!!.text.endsWith("its screen: error 5"))
        assertNull(PrivacyScreen.news(PrivacyModeState.PrvStateUnknown, ""))
    }
}
