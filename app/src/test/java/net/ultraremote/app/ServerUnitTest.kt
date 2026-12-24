package net.ultraremote.app

import com.google.protobuf.ByteString
import net.ultraremote.app.proto.IdPk
import net.ultraremote.app.protocol.pc.RelayConnector.relayAddress
import net.ultraremote.app.protocol.pc.PcProtocolEngine
import net.ultraremote.app.protocol.pc.PeerConnector
import net.ultraremote.app.protocol.pc.UntrustedPc
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUnitTest {

    @Test
    fun relay_comes_from_the_server_answer() {
        assertEquals("rs-sg.example.com" to 21117, relayAddress("rs-sg.example.com", "id.example.com"))
        assertEquals("relay.example.com" to 443, relayAddress("relay.example.com:443", "id.example.com"))
        for (own in listOf("", "127.0.0.1", "127.0.0.1:21117", "localhost"))
            assertEquals("192.168.0.10" to 21117, relayAddress(own, "192.168.0.10"))
    }

    @Test
    fun nothing_is_contacted_without_a_server_and_its_key() {
        for ((host, key) in listOf("" to "", "" to "key", "192.168.0.10" to "", " " to "key")) {
            val stages = mutableListOf<String>()
            val problem = assertThrows(UntrustedPc::class.java) { PeerConnector(host, key).open("111") { _, _, text -> stages += text } }
            assertTrue(problem.message!!.contains("in Settings"))
            assertTrue(stages.isEmpty())
        }
    }

    @Test
    fun a_key_signed_for_another_id_is_refused() {
        val idPk = IdPk.newBuilder().setId("111").setPk(ByteString.copyFrom(byteArrayOf(1, 2))).build()
        assertArrayEquals(byteArrayOf(1, 2), PcProtocolEngine.peerKeyFrom(idPk, "111"))
        assertThrows(IllegalStateException::class.java) { PcProtocolEngine.peerKeyFrom(idPk, "222") }
    }
}
