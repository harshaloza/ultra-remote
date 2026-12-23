package net.ultraremote.app.protocol.rustdesk

import android.util.Log
import net.ultraremote.app.proto.ConnType
import net.ultraremote.app.proto.NatType
import net.ultraremote.app.proto.PunchHoleRequest
import net.ultraremote.app.proto.PunchHoleResponse
import net.ultraremote.app.proto.RendezvousMessage
import net.ultraremote.app.transport.TcpTransport
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/**
 * Talks to a RustDesk-style rendezvous / ID server (hbbs, default port 21116).
 *
 * This implements the real `RendezvousMessage` exchange against the generated schema:
 *   → PunchHoleRequest { id, conn_type = DEFAULT_CONN, nat_type, version }
 *   ← PunchHoleResponse (peer socket_addr + pk + relay_server) or RelayResponse or a failure.
 *
 * Addresses come back AddrMangle-encoded and are decoded via [AddrMangle].
 *
 * We announce a symmetric NAT, so the peer goes straight to a relay instead of hole-punching.
 */
class RendezvousClient(
    private val host: String,
    private val port: Int = DEFAULT_PORT,
    private val clientVersion: String = CLIENT_VERSION,
    private val licenceKey: String = "",
) {
    private val transport = TcpTransport()

    fun open() = transport.connect(host, port)

    fun requestPunchHole(partnerId: String): PunchResult {
        require(partnerId.isNotBlank()) { "Partner ID must not be blank" }

        val request = RendezvousMessage.newBuilder()
            .setPunchHoleRequest(
                PunchHoleRequest.newBuilder()
                    .setId(partnerId)
                    .setConnType(ConnType.DEFAULT_CONN)
                    .setNatType(NatType.SYMMETRIC)
                    .setVersion(clientVersion)
                    .setLicenceKey(licenceKey)
            )
            .build()
        // Like the official client: ask up to three times, waiting a little longer each time.
        for (attempt in 1..3) {
            transport.setReadTimeout(attempt * 3_000)
            transport.sendFrame(request.toByteArray())
            try {
                return awaitAnswer()
            } catch (e: SocketTimeoutException) {
                Log.w(TAG, "no answer to attempt $attempt")
            }
        }
        return PunchResult.Failed("The server didn't answer. Please try again.")
    }

    /** Read until we get a terminal rendezvous message or the channel ends. */
    private fun awaitAnswer(): PunchResult {
        while (true) {
            val body = transport.receiveFrame() ?: return PunchResult.Failed("Rendezvous closed")
            val msg = runCatching { RendezvousMessage.parseFrom(body) }.getOrNull()
            if (msg == null) {
                Log.w(TAG, "Unparseable rendezvous frame, ${body.size} bytes")
                continue
            }
            Log.d(TAG, "rendezvous msg: ${msg.unionCase}")

            when {
                msg.hasPunchHoleResponse() -> {
                    val r = msg.punchHoleResponse
                    Log.d(
                        TAG,
                        "PunchHoleResponse failure=${r.failure} other='${r.otherFailure}' " +
                            "addrLen=${r.socketAddr.size()} relay='${r.relayServer}' pkLen=${r.pk.size()} isUdp=${r.isUdp}",
                    )
                    // A real hit carries a peer socket address; otherwise it's a failure
                    // (ID_NOT_EXIST is enum value 0, so we must NOT treat 0 as success).
                    if (r.socketAddr.isEmpty) {
                        return PunchResult.Failed(
                            r.otherFailure.ifEmpty {
                                when (r.failure) {
                                    PunchHoleResponse.Failure.ID_NOT_EXIST -> "This ID isn't known to the server"
                                    PunchHoleResponse.Failure.OFFLINE -> "The PC is offline"
                                    PunchHoleResponse.Failure.LICENSE_MISMATCH -> "Wrong server key. Check Settings."
                                    else -> "The PC is unavailable (${r.failure})"
                                }
                            }
                        )
                    }
                    val peer = AddrMangle.decode(r.socketAddr.toByteArray())
                    Log.d(TAG, "peer decoded: ${peer.hostString}:${peer.port}")
                    return PunchResult.Direct(
                        peer = peer,
                        relayServer = r.relayServer,
                        peerSignPk = r.pk.toByteArray(),
                        isLocal = r.isLocal,
                    )
                }

                msg.hasRelayResponse() -> {
                    val r = msg.relayResponse
                    Log.d(TAG, "RelayResponse relay='${r.relayServer}' uuid='${r.uuid}' pkLen=${r.pk.size()}")
                    if (r.refuseReason.isNotEmpty()) return PunchResult.Failed(r.refuseReason)
                    return PunchResult.Relay(
                        relayServer = r.relayServer,
                        uuid = r.uuid,
                        peerSignPk = r.pk.toByteArray(),
                    )
                }
            }
        }
    }

    fun close() = transport.close()

    sealed interface PunchResult {
        data class Direct(
            val peer: InetSocketAddress,
            val relayServer: String,
            val peerSignPk: ByteArray,
            /** The peer is on our own network and [peer] is its address there. */
            val isLocal: Boolean,
        ) : PunchResult

        data class Relay(
            val relayServer: String,
            val uuid: String,
            val peerSignPk: ByteArray,
        ) : PunchResult

        data class Failed(val reason: String) : PunchResult
    }

    companion object {
        const val DEFAULT_PORT = 21116
        const val CLIENT_VERSION = "1.2.3"
        private const val TAG = "UltraRemoteRDV"
    }
}
