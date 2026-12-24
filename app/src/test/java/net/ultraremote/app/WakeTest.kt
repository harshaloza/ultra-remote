package net.ultraremote.app

import net.ultraremote.app.proto.PeerDiscovery
import net.ultraremote.app.proto.RendezvousMessage
import net.ultraremote.app.wake.DISCOVERY_PING
import net.ultraremote.app.wake.WakeAddress
import net.ultraremote.app.wake.awaitAddress
import net.ultraremote.app.wake.broadcastOf
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

class WakeTest {
    @Test fun addresses_are_read_in_every_usual_form() {
        for (t in listOf("E4-A8-DF-00-11-22", "e4:a8:df:00:11:22", " e4a8.df00.1122 ", "E4A8DF001122")) assertEquals("E4:A8:DF:00:11:22", WakeAddress.parse(t))
        for (t in listOf("", "E4:A8:DF:00:11", "E4:A8:DF:00:11:2G", "00:00:00:00:00:00", "FF:FF:FF:FF:FF:FF", "192.168.0.10", "E4:A8:DF:00:11:22:33"))
            assertNull(t, WakeAddress.parse(t))
    }

    @Test fun the_signal_is_ff_and_the_address_16_times() {
        val s = WakeAddress.signal("E4:A8:DF:00:11:22")
        assertEquals("FF".repeat(6) + "E4A8DF001122".repeat(16), s.joinToString("") { "%02X".format(it) })
    }

    @Test fun the_signal_goes_to_the_whole_network() {
        fun of(ip: String, prefix: Int) = InetAddress.getByAddress(broadcastOf(InetAddress.getByName(ip).address, prefix)).hostAddress
        assertEquals("192.168.0.255", of("192.168.0.20", 24))
        assertEquals("172.25.79.255", of("172.25.64.1", 20))
        assertEquals("10.0.0.7", of("10.0.0.5", 30))
        assertEquals("10.0.0.5", of("10.0.0.5", 32))
    }

    @Test fun only_the_right_pc_is_believed() = DatagramSocket(0, InetAddress.getLoopbackAddress()).use { phone ->
        DatagramSocket().use { pc ->
            fun send(b: ByteArray) = pc.send(DatagramPacket(b, b.size, phone.localAddress, phone.localPort))
            fun answer(id: String, mac: String) = RendezvousMessage.newBuilder()
                .setPeerDiscovery(PeerDiscovery.newBuilder().setCmd("pong").setId(id).setMac(mac)).build().toByteArray()
            send(byteArrayOf(-1, -1, -1))
            send(DISCOVERY_PING)
            send(answer("2", "11:11:11:11:11:11"))
            send(answer("1", ""))
            assertNull(phone.awaitAddress("1", 200))
            send(answer("2", "10:11:11:11:11:11"))
            send(answer("1", "e4:a8:df:00:11:22"))
            assertEquals("E4:A8:DF:00:11:22", phone.awaitAddress("1", 2_000))
        }
    }

    @Test fun the_question_is_what_the_windows_program_expects() =
        // Field 22 of RendezvousMessage, holding field 1 = "ping".
        assertArrayEquals(byteArrayOf(0xB2.toByte(), 1, 6, 10, 4) + "ping".toByteArray(), DISCOVERY_PING)
}
