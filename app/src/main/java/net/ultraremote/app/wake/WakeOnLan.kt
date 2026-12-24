package net.ultraremote.app.wake

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import net.ultraremote.app.proto.PeerDiscovery
import net.ultraremote.app.proto.RendezvousMessage
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException

/** The hardware (MAC) address of a PC's network port, which a sleeping PC still listens for. */
object WakeAddress {
    /** As "E4:A8:DF:00:11:22", or null if [text] isn't the address of one device. */
    fun parse(text: String): String? {
        val digits = text.filterNot { it.isWhitespace() || it in ":-." }.uppercase()
        if (digits.length != 12 || !digits.all { it in '0'..'9' || it in 'A'..'F' }) return null
        val group = digits.substring(0, 2).toInt(16) and 1 == 1 // meant for many devices, not one
        return if (group || digits.all { it == '0' }) null else digits.chunked(2).joinToString(":")
    }

    /** Six bytes of FF and then the address 16 times: what network cards wake up for. */
    fun signal(address: String): ByteArray {
        val mac = address.split(":").map { it.toInt(16).toByte() }.toByteArray()
        require(mac.size == 6)
        return ByteArray(6) { -1 } + ByteArray(16 * 6) { mac[it % 6] }
    }
}

/** The last address of the network that [address] is in; everything sent there reaches all its devices. */
fun broadcastOf(address: ByteArray, prefix: Int): ByteArray =
    ByteArray(4) { i -> (address[i].toInt() or (0xFF shr (prefix - i * 8).coerceIn(0, 8))).toByte() }

/** Wakes PCs, and asks them for their address, in the network the phone is in. Both block. */
class WakeOnLan(context: Context) {
    private val networks = context.getSystemService(ConnectivityManager::class.java)

    /** False when the phone isn't on Wi-Fi (or a cable), so nothing could be sent. */
    fun wake(address: String): Boolean {
        val signal = WakeAddress.signal(address)
        return onLocalNetworks { socket, targets ->
            var sent = false
            repeat(TIMES) { round ->
                if (round > 0) Thread.sleep(PAUSE_MS)
                for (to in targets) sent = socket.trySend(signal, to, WAKE_PORT) || sent
            }
            sent.takeIf { it }
        } ?: false
    }

    /** Asks for the address of the PC with this ID. Only a PC that is on, with the program installed, answers. */
    fun find(partnerId: String): String? = onLocalNetworks { socket, targets ->
        for (to in targets) socket.trySend(DISCOVERY_PING, to, DISCOVERY_PORT)
        socket.awaitAddress(partnerId, FIND_MS)
    }

    /**
     * Runs [use] on each Wi-Fi or cable network until it gives a result. The network is chosen by hand because
     * with a VPN on, such as Tailscale, Android could send this into the VPN, where no sleeping PC can hear it.
     */
    @Suppress("DEPRECATION") // the replacement only reports networks later, through callbacks
    private fun <T : Any> onLocalNetworks(use: (DatagramSocket, List<InetAddress>) -> T?): T? {
        for (network in networks.allNetworks) {
            val can = networks.getNetworkCapabilities(network) ?: continue
            val local = can.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || can.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (!local || !can.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue
            val own = networks.getLinkProperties(network)?.linkAddresses.orEmpty().filter { it.address is Inet4Address }
            if (own.isEmpty()) continue
            val targets = own.map { InetAddress.getByAddress(broadcastOf(it.address.address, it.prefixLength)) } +
                InetAddress.getByAddress(ByteArray(4) { -1 })
            try {
                DatagramSocket().use { socket ->
                    network.bindSocket(socket)
                    socket.broadcast = true
                    use(socket, targets)?.let { return it }
                }
            } catch (_: IOException) {
                // This network went away; try the next.
            }
        }
        return null
    }

    private fun DatagramSocket.trySend(data: ByteArray, to: InetAddress, port: Int): Boolean = try {
        send(DatagramPacket(data, data.size, to, port))
        true
    } catch (_: IOException) {
        false
    }

    private companion object {
        const val WAKE_PORT = 9
        const val TIMES = 3 // nothing confirms that it arrived
        const val PAUSE_MS = 150L
        const val DISCOVERY_PORT = 21119
        const val FIND_MS = 2_000L
    }
}

/** The PC program's question to all PCs in the network. It says nothing about this phone. */
internal val DISCOVERY_PING: ByteArray = RendezvousMessage.newBuilder()
    .setPeerDiscovery(PeerDiscovery.newBuilder().setCmd("ping")).build().toByteArray()

/** Waits for the answer of the PC with this ID, and ignores everything else. */
internal fun DatagramSocket.awaitAddress(partnerId: String, forMs: Long): String? {
    val end = System.nanoTime() + forMs * 1_000_000
    val packet = DatagramPacket(ByteArray(2048), 2048)
    while (true) {
        val left = (end - System.nanoTime()) / 1_000_000
        if (left <= 0) return null
        soTimeout = left.toInt()
        packet.length = 2048
        try {
            receive(packet)
        } catch (_: SocketTimeoutException) {
            return null
        }
        val answer = try {
            RendezvousMessage.parseFrom(packet.data.copyOf(packet.length)).peerDiscovery
        } catch (_: IOException) {
            continue // not from the PC program
        }
        if (answer.cmd == "pong" && answer.id == partnerId) WakeAddress.parse(answer.mac)?.let { return it }
    }
}
