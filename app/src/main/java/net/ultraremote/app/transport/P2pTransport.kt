package net.ultraremote.app.transport

import java.net.InetSocketAddress
import java.net.Socket

/**
 * Direct peer-to-peer transport. After the rendezvous server exchanges each side's public
 * endpoint, both peers simultaneously dial the other (NAT hole-punching). The socket that
 * connects first is adopted as the live channel.
 */
class P2pTransport : TcpTransport() {

    /**
     * Attempt a direct connection to the peer's punched endpoint.
     * @return true if the direct socket was established and adopted.
     */
    fun tryHolePunch(peerHost: String, peerPort: Int, localPort: Int, timeoutMs: Int = 3_000): Boolean {
        return runCatching {
            val s = Socket()
            s.reuseAddress = true
            if (localPort > 0) s.bind(InetSocketAddress(localPort))
            s.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
            adopt(s)
            true
        }.getOrDefault(false)
    }
}
