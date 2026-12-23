package net.ultraremote.app.protocol.rustdesk

import android.util.Log
import net.ultraremote.app.proto.ConnType
import net.ultraremote.app.proto.RendezvousMessage
import net.ultraremote.app.proto.RequestRelay
import net.ultraremote.app.transport.TcpTransport
import net.ultraremote.app.transport.Transport
import java.util.UUID

/**
 * Establishes a relayed channel to the peer, mirroring rustdesk/src/client.rs request_relay +
 * create_relay:
 *   1. Ask the rendezvous server (hbbs) to coordinate a relay for a fresh uuid — this signals the
 *      peer to dial the relay with the same uuid.
 *   2. Connect to the relay server (hbbr, port 21117) and send RequestRelay{uuid, licence_key}.
 *      hbbr pairs the two connections by uuid; from then on it is a transparent byte pipe, over
 *      which the normal secure handshake ([RustDeskSession]) runs.
 *
 * Both ends use the relay server named in the rendezvous answer.
 */
object RelayConnector {

    private const val TAG = "UltraRemoteRelay"
    private const val RELAY_PORT = 21117
    private const val RENDEZVOUS_PORT = 21116

    /**
     * @param relayServer the relay from the rendezvous answer, as `host` or `host:port`.
     * @param preCoordinatedUuid the uuid from the initial `RelayResponse`. The peer has already been
     *        told to dial the relay with it, so connect at once: both sides must be at hbbr at the
     *        same time to pair. When null, ask the peer (through hbbs) to come to the relay first.
     */
    fun connect(
        rendezvousHost: String,
        relayServer: String,
        peerId: String,
        licenceKey: String,
        preCoordinatedUuid: String?,
    ): Transport {
        val (host, port) = relayAddress(relayServer, rendezvousHost)
        val uuid = preCoordinatedUuid?.ifEmpty { null }
            ?: coordinate(rendezvousHost, relayServer.ifEmpty { host }, peerId, licenceKey)

        val relay = TcpTransport()
        try {
            // The host probes latency every few seconds, so a long silence means the link is dead.
            relay.connect(host, port, readTimeoutMs = 20_000)
            val create = RendezvousMessage.newBuilder()
                .setRequestRelay(
                    RequestRelay.newBuilder()
                        .setLicenceKey(licenceKey)
                        .setId(peerId)
                        .setUuid(uuid)
                        .setConnType(ConnType.DEFAULT_CONN)
                )
                .build()
            relay.sendFrame(create.toByteArray())
        } catch (e: Exception) {
            relay.close()
            throw e
        }
        Log.d(TAG, "relay channel open to $host:$port")
        return relay
    }

    /** Tell the peer to come to the relay and wait until it says it is there. Returns the uuid. */
    private fun coordinate(rendezvousHost: String, relayServer: String, peerId: String, licenceKey: String): String {
        val uuid = UUID.randomUUID().toString()
        val hbbs = TcpTransport()
        try {
            hbbs.connect(rendezvousHost, RENDEZVOUS_PORT, readTimeoutMs = 10_000)
            val req = RendezvousMessage.newBuilder()
                .setRequestRelay(
                    RequestRelay.newBuilder().setId(peerId).setUuid(uuid)
                        .setRelayServer(relayServer).setSecure(true).setLicenceKey(licenceKey)
                ).build()
            hbbs.sendFrame(req.toByteArray())
            while (true) {
                val body = hbbs.receiveFrame() ?: error("server closed the connection")
                val msg = runCatching { RendezvousMessage.parseFrom(body) }.getOrNull() ?: continue
                if (!msg.hasRelayResponse()) continue
                check(msg.relayResponse.refuseReason.isEmpty()) { msg.relayResponse.refuseReason }
                return uuid
            }
        } finally {
            hbbs.close()
        }
    }

    /**
     * Where to reach the relay. A test host on the server's own machine advertises a loopback
     * address, which only means "same machine as the ID server" to us.
     */
    fun relayAddress(advertised: String, rendezvousHost: String): Pair<String, Int> {
        val host = advertised.substringBefore(':')
        val port = advertised.substringAfter(':', "").toIntOrNull() ?: RELAY_PORT
        val unusable = host.isEmpty() || host == "localhost" || host.startsWith("127.")
        return (if (unusable) rendezvousHost else host) to port
    }
}
