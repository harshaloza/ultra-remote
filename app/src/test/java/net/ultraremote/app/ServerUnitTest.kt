package net.ultraremote.app

import com.google.protobuf.ByteString
import net.ultraremote.app.proto.IdPk
import net.ultraremote.app.protocol.rustdesk.RelayConnector.relayAddress
import net.ultraremote.app.protocol.rustdesk.RustDeskProtocolEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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
    fun public_key_is_used_only_for_the_public_server() {
        val public = RustDeskProtocolEngine.effectiveKey(RustDeskProtocolEngine.DEFAULT_RENDEZVOUS, "")
        assertEquals(32, java.util.Base64.getDecoder().decode(public).size)
        assertEquals("", RustDeskProtocolEngine.effectiveKey("192.168.0.10", ""))
        assertEquals("mine", RustDeskProtocolEngine.effectiveKey("192.168.0.10", "mine"))
    }

    @Test
    fun a_key_signed_for_another_id_is_refused() {
        val idPk = IdPk.newBuilder().setId("111").setPk(ByteString.copyFrom(byteArrayOf(1, 2))).build()
        assertArrayEquals(byteArrayOf(1, 2), RustDeskProtocolEngine.peerKeyFrom(idPk, "111"))
        assertThrows(IllegalStateException::class.java) { RustDeskProtocolEngine.peerKeyFrom(idPk, "222") }
    }
}
