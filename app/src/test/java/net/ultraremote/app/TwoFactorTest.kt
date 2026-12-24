package net.ultraremote.app

import net.ultraremote.app.proto.Auth2FA
import net.ultraremote.app.proto.LoginResponse
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.PeerInfo
import net.ultraremote.app.protocol.rustdesk.LoginAnswer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TwoFactorTest {
    private fun error(text: String, asked: Boolean = false) = LoginAnswer.of(LoginResponse.newBuilder().setError(text).build(), asked)

    @Test fun the_pc_asks_for_a_code_and_again_after_a_wrong_one() {
        assertEquals(LoginAnswer.CodeNeeded(null), error("2FA Required"))
        assertTrue((error("Wrong 2FA Code", asked = true) as LoginAnswer.CodeNeeded).problem!!.contains("isn't right"))
        assertTrue((error("Please try 1 minute later", asked = true) as LoginAnswer.CodeNeeded).problem!!.contains("minute"))
    }

    @Test fun other_refusals_still_end_the_login() {
        assertEquals(LoginAnswer.Refused("Wrong Password"), error("Wrong Password"))
        assertEquals(LoginAnswer.Refused("Please try 1 minute later"), error("Please try 1 minute later")) // about the password
        assertEquals(LoginAnswer.Refused("Too many wrong attempts"), error("Too many wrong attempts", asked = true))
        assertTrue(LoginAnswer.of(LoginResponse.getDefaultInstance(), true) is LoginAnswer.Refused)
    }

    @Test fun a_right_code_signs_in() {
        val answer = LoginResponse.newBuilder().setPeerInfo(PeerInfo.newBuilder().setHostname("OFFICE")).build()
        assertEquals("OFFICE", (LoginAnswer.of(answer, true) as LoginAnswer.Accepted).pc.hostname)
    }

    @Test fun the_code_is_sent_the_way_rustdesk_expects() =
        // Field 27 of Message, holding field 1 = the code, and nothing about remembering this phone.
        assertArrayEquals(
            byteArrayOf(0xDA.toByte(), 1, 8, 10, 6) + "012345".toByteArray(),
            Message.newBuilder().setAuth2Fa(Auth2FA.newBuilder().setCode("012345")).build().toByteArray(),
        )
}
