package net.ultraremote.app

import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.proto.ImageQuality
import net.ultraremote.app.proto.OptionMessage
import net.ultraremote.app.protocol.rustdesk.AddrMangle
import net.ultraremote.app.protocol.rustdesk.FrameRateGovernor
import net.ultraremote.app.protocol.rustdesk.RustDeskAuth
import net.ultraremote.app.protocol.rustdesk.RustDeskSession
import net.ultraremote.app.transport.BytesCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ProtocolUnitTest {

    @Test fun bytescodec_header_roundtrip_covers_all_header_widths() {
        // 1-, 2-, 3- and 4-byte header boundaries from RustDesk's BytesCodec.
        for (n in intArrayOf(0, 1, 0x3F, 0x40, 0x3FFF, 0x4000, 0x3FFFFF, 0x400000, 1_000_000)) {
            val header = BytesCodec.encodeHeader(n)
            val expectedWidth = when {
                n <= 0x3F -> 1; n <= 0x3FFF -> 2; n <= 0x3FFFFF -> 3; else -> 4
            }
            assertEquals("header width for $n", expectedWidth, header.size)
            var i = 0
            val decoded = BytesCodec.decodeHeader { if (i < header.size) header[i++].toInt() and 0xFF else -1 }
            assertEquals("length $n", n, decoded)
        }
    }

    @Test fun bytescodec_decode_returns_minus_one_on_eof() {
        assertEquals(-1, BytesCodec.decodeHeader { -1 })
    }

    @Test fun password_hash_matches_rustdesk_algorithm_shape() {
        val pw = "hunter2".toByteArray()
        val a = RustDeskAuth.hashPassword(pw, salt = "abc", challenge = "xyz")
        val b = RustDeskAuth.hashPassword(pw, salt = "abc", challenge = "xyz")
        assertArrayEquals("deterministic", a, b)
        assertEquals("sha256 output is 32 bytes", 32, a.size)
        assertNotEquals("salt is mixed in", a.toList(), RustDeskAuth.hashPassword(pw, "ABC", "xyz").toList())
        assertNotEquals("challenge is mixed in", a.toList(), RustDeskAuth.hashPassword(pw, "abc", "XYZ").toList())
    }

    @Test fun addrmangle_decodes_ipv6_form() {
        // 16 IPv6 bytes (::1) followed by a little-endian port (0x1234 = 4660).
        val ip = ByteArray(16).also { it[15] = 1 }
        val mangled = ip + byteArrayOf(0x34, 0x12)
        val addr = AddrMangle.decode(mangled)
        assertEquals(4660, addr.port)
        assertEquals("0:0:0:0:0:0:0:1", addr.address.hostAddress)
    }

    @Test fun login_request_addresses_the_host_by_its_own_id() {
        val pw = byteArrayOf(1, 2, 3)
        val lr = RustDeskSession.buildLoginRequest("111222333", pw, "my-id", "Phone", 7L)
        assertEquals("host replies Offline unless username is its id", "111222333", lr.username)
        assertEquals("my-id", lr.myId)
        assertArrayEquals(pw, lr.password.toByteArray())
        // The host only offers codecs we claim, and must not wait for an ack after each frame.
        assertEquals(1, lr.option.supportedDecoding.abilityVp9)
        assertEquals(0, lr.option.supportedDecoding.abilityH264)
        assertEquals(false, lr.videoAckRequired)
        // Wi-Fi keeps the host's own defaults.
        assertEquals(0, lr.option.customFps)
        assertEquals(ImageQuality.NotSet, lr.option.imageQuality)
    }

    @Test fun mobile_data_asks_for_a_lighter_picture_and_a_limit() {
        val o = RustDeskSession.buildLoginRequest("1", byteArrayOf(1), "me", "Phone", 7L, slowNetwork = true).option
        assertEquals(FrameRateGovernor.START_FPS, o.customFps)
        assertEquals(ImageQuality.Low, o.imageQuality)
        assertEquals("the usual options still apply", 1, o.supportedDecoding.abilityVp9)
        assertEquals(OptionMessage.BoolOption.Yes, o.disableAudio)
    }

    @Test fun typed_password_reaches_one_session_then_is_forgotten() {
        ConnectionManager.offerPassword("s3cret")
        assertEquals("s3cret", ConnectionManager.takePassword().password)
        assertEquals("", ConnectionManager.takePassword().password)
    }
}
