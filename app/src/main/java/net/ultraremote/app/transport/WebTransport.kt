package net.ultraremote.app.transport

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Where the PC's web gate (web-gate/ in this repository) can be reached from the internet, and the secret that it wants.
 * @param address `host` or `host:port`
 */
data class WebAddress(val address: String, val secret: String) {
    val host get() = address.substringBefore(':')
    val port get() = address.substringAfter(':', "443").toInt()

    override fun toString() = "WebAddress($address)" // never the secret

    companion object {
        private val ADDRESS = Regex("[A-Za-z0-9]([A-Za-z0-9-]{0,62}\\.)+[A-Za-z]{2,63}(:[1-9][0-9]{0,4})?")
        private val SECRET = Regex("[0-9a-f]{64}")

        /** Null if there is none, or it isn't complete. */
        fun of(address: String, secret: String): WebAddress? =
            WebAddress(address, secret).takeIf { address.length <= 253 && ADDRESS.matches(address) && SECRET.matches(secret) && it.port <= 65535 }
    }
}

/** The gate closed the door: this phone's secret is an old one, or nobody is behind the address. The two look the same from outside. */
class NotLetIn : IOException("The PC doesn't let this phone in over the internet. Scan a new code on the PC. If you just did, check that its web gate is running.")

/** A connection to the user's own server through the web gate: inside TLS, so any network that allows web pages allows it. */
class WebTransport(private val secure: (Socket, WebAddress) -> Socket = ::tls) : TcpTransport() {

    enum class Server(val letter: Char) { ID('i'), RELAY('r') }

    private var letIn = false

    fun connect(web: WebAddress, server: Server, timeoutMs: Int = 8_000, readTimeoutMs: Int = 0) {
        val plain = dial(web.host, web.port, timeoutMs)
        try {
            plain.soTimeout = timeoutMs // for the TLS handshake
            val s = secure(plain, web)
            s.soTimeout = readTimeoutMs
            adopt(s)
            val secret = ByteArray(32) { web.secret.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
            sendRaw("URG1${server.letter}".toByteArray() + secret)
        } catch (e: Exception) {
            plain.close()
            throw e
        }
    }

    /** The gate says `K` before anything else; not waiting for it earlier saves a round trip. */
    override fun receiveFrame(): ByteArray? {
        if (!letIn) {
            val answer = try {
                readRaw()
            } catch (e: SocketException) {
                throw NotLetIn() // closed so soon that what this phone already sent was refused
            }
            if (answer != 'K'.code) throw NotLetIn()
            letIn = true
        }
        return super.receiveFrame()
    }

    companion object {
        /** Checks that the certificate belongs to the address. */
        fun tls(plain: Socket, web: WebAddress): Socket {
            val s = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, web.host, web.port, true) as SSLSocket
            s.sslParameters = s.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            s.startHandshake()
            return s
        }
    }
}
