package net.ultraremote.app.protocol.pc

import net.ultraremote.app.transport.TcpTransport
import net.ultraremote.app.transport.WebAddress
import net.ultraremote.app.transport.WebTransport
import java.net.InetSocketAddress
import java.net.Socket

/** One way to the user's ID server and relay: straight to [host], or through the PC's web gate when [web] is given. */
class ServerRoute(val host: String, private val web: WebAddress? = null, private val newWeb: () -> WebTransport = { WebTransport() }) {

    val isWeb get() = web != null

    fun idServer(readTimeoutMs: Int = 0): TcpTransport =
        if (web != null) newWeb().also { it.connect(web, WebTransport.Server.ID, readTimeoutMs = readTimeoutMs) }
        else TcpTransport().also { it.connect(host, RendezvousClient.DEFAULT_PORT, readTimeoutMs = readTimeoutMs) }

    /** @param advertised the relay that the ID server named. The gate has only one, its own. */
    fun relay(advertised: String, readTimeoutMs: Int): TcpTransport {
        if (web != null) return newWeb().also { it.connect(web, WebTransport.Server.RELAY, readTimeoutMs = readTimeoutMs) }
        val (relayHost, port) = RelayConnector.relayAddress(advertised, host)
        return TcpTransport().also { it.connect(relayHost, port, readTimeoutMs = readTimeoutMs) }
    }

    companion object {
        private const val PATIENCE_MS = 1_500

        /** Straight if the server answers soon, because that is the faster way; else through the web, if the PC has set that up. */
        fun find(host: String, web: WebAddress?, answers: (String) -> Boolean = ::answers) =
            ServerRoute(host, web.takeIf { it != null && !answers(host) })

        private fun answers(host: String): Boolean = runCatching {
            Socket().use { it.connect(InetSocketAddress(host, RendezvousClient.DEFAULT_PORT), PATIENCE_MS) }
        }.isSuccess
    }
}
