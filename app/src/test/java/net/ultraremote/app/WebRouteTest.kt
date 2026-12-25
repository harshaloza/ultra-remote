package net.ultraremote.app

import net.ultraremote.app.protocol.pc.ServerRoute
import net.ultraremote.app.transport.NotLetIn
import net.ultraremote.app.transport.WebAddress
import net.ultraremote.app.transport.WebTransport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import javax.net.ssl.SSLException
import kotlin.concurrent.thread

class WebRouteTest {
    private val secret = "00ff" + "1a".repeat(30)
    private fun web(port: Int) = WebAddress("localhost:$port", secret)

    /** A gate that keeps the hello, answers [letIn], then sends every byte back. */
    private fun gate(letIn: ByteArray): Pair<Int, MutableList<ByteArray>> {
        val server = ServerSocket(0, 5, InetAddress.getByName("localhost"))
        val hellos = mutableListOf<ByteArray>()
        thread(isDaemon = true) {
            while (true) server.accept().use { s ->
                hellos += s.getInputStream().readNBytes(37)
                s.getOutputStream().write(letIn)
                if (letIn.isNotEmpty()) runCatching { s.getInputStream().transferTo(s.getOutputStream()) }
            }
        }
        return server.localPort to hellos
    }

    private fun route(port: Int) = ServerRoute("10.0.0.5", web(port)) { WebTransport { plain, _ -> plain } }

    @Test fun framesPassTheGate() {
        val (port, hellos) = gate("K".toByteArray())
        val big = ByteArray(300_000) { it.toByte() }
        for (server in listOf(route(port).idServer(), route(port).relay("192.168.7.7:21117", 5_000))) server.use {
            it.setReadTimeout(5_000)
            it.sendFrame(byteArrayOf(1, 2, 3))
            it.sendFrame(big)
            assertArrayEquals(byteArrayOf(1, 2, 3), it.receiveFrame())
            assertArrayEquals(big, it.receiveFrame())
        }
        val bytes = byteArrayOf(0, -1) + ByteArray(30) { 0x1a }
        assertArrayEquals("URG1i".toByteArray() + bytes, hellos[0])
        assertArrayEquals("URG1r".toByteArray() + bytes, hellos[1])
    }

    /** A refusal can come as a normal end or as a broken connection. */
    @Test fun aClosedGateSaysWhatToDo() {
        for (abruptly in listOf(false, true)) {
            val server = ServerSocket(0, 5, InetAddress.getByName("localhost"))
            thread(isDaemon = true) {
                server.accept().run {
                    getInputStream().readNBytes(37)
                    if (abruptly) setSoLinger(true, 0)
                    close()
                }
            }
            val problem = assertThrows(NotLetIn::class.java) { route(server.localPort).idServer().use { it.receiveFrame() } }
            assertTrue(problem.message!!.contains("Scan a new code on the PC"))
        }
    }

    /** This test's gate speaks no TLS, as a stranger on the way might. The secret must not be sent. */
    @Test fun nothingIsSentWithoutTls() {
        val (port, hellos) = gate("K".toByteArray())
        assertThrows(SSLException::class.java) { WebTransport().connect(web(port), WebTransport.Server.ID, timeoutMs = 3_000) }
        assertTrue(hellos.none { String(it, Charsets.ISO_8859_1).contains("URG1") })
    }

    @Test fun theWebIsOnlyUsedWhenTheServerDoesNotAnswer() {
        assertFalse(ServerRoute.find("a", web(1)) { true }.isWeb)
        assertTrue(ServerRoute.find("a", web(1)) { false }.isWeb)
        assertFalse(ServerRoute.find("a", null) { error("no need to ask") }.isWeb)
        assertEquals("a", ServerRoute.find("a", web(1)) { false }.host)
    }
}
