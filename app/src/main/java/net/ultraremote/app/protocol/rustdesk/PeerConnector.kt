package net.ultraremote.app.protocol.rustdesk

import android.util.Base64
import net.ultraremote.app.domain.model.SessionState
import net.ultraremote.app.domain.model.TransportKind
import net.ultraremote.app.proto.IdPk
import net.ultraremote.app.transport.P2pTransport
import net.ultraremote.app.transport.Transport

/** Someone else may be answering for the PC; trying again would be no better. */
class UntrustedPc(message: String) : Exception(message)

/** Finds a PC through the ID server and opens a channel to it: directly on the same network, else by relay. */
class PeerConnector(private val rendezvousHost: String, private val key: String) {

    class Opened(val transport: Transport, val peerSignPk: ByteArray, val kind: TransportKind)

    /** Blocks. Throws with a message for the user when the PC can't be reached. */
    fun open(peerId: String, stage: (SessionState, TransportKind, String) -> Unit = { _, _, _ -> }): Opened {
        stage(SessionState.RESOLVING, TransportKind.NONE, "Finding the PC…")
        val rendezvous = RendezvousClient(rendezvousHost, licenceKey = key)
        val punch = try {
            rendezvous.open()
            rendezvous.requestPunchHole(peerId)
        } catch (e: Exception) {
            error("Can't reach the server. Check your internet connection. (${e.message})")
        } finally {
            rendezvous.close()
        }
        return when (punch) {
            is RendezvousClient.PunchResult.Failed -> error(punch.reason)
            is RendezvousClient.PunchResult.Relay ->
                relay(verifiedKey(punch.peerSignPk, peerId), punch.relayServer, punch.uuid, peerId, stage)
            is RendezvousClient.PunchResult.Direct -> {
                val pk = verifiedKey(punch.peerSignPk, peerId)
                direct(punch, stage)?.let { Opened(it, pk, TransportKind.DIRECT_P2P) }
                    ?: relay(pk, punch.relayServer, null, peerId, stage)
            }
        }
    }

    private fun verifiedKey(signedPk: ByteArray, peerId: String): ByteArray = try {
        // The server vouches for the peer's identity as `sign(IdPk{id, pk}, server_sk)`.
        check(key.isNotEmpty()) { "enter this server's key in Settings" }
        val opened = RustDeskSecureChannel().openServerSigned(signedPk, Base64.decode(key, Base64.DEFAULT))
        RustDeskProtocolEngine.peerKeyFrom(IdPk.parseFrom(opened), peerId)
    } catch (e: Exception) {
        throw UntrustedPc("Can't verify this PC: ${e.message}")
    }

    /** On the same network try the PC directly, which is faster; a firewall may block that. */
    private fun direct(
        punch: RendezvousClient.PunchResult.Direct,
        stage: (SessionState, TransportKind, String) -> Unit,
    ): Transport? {
        if (!punch.isLocal) return null
        stage(SessionState.PUNCHING, TransportKind.NONE, "Connecting on your network…")
        val t = P2pTransport()
        val open = t.tryHolePunch(punch.peer.address.hostAddress ?: "", punch.peer.port, localPort = 0, timeoutMs = 1_500)
        return if (open) t else null
    }

    private fun relay(
        peerSignPk: ByteArray, relayServer: String, uuid: String?, peerId: String,
        stage: (SessionState, TransportKind, String) -> Unit,
    ): Opened {
        stage(SessionState.RELAY_FALLBACK, TransportKind.RELAY, "Connecting through the server…")
        val t = try {
            RelayConnector.connect(
                rendezvousHost = rendezvousHost,
                relayServer = relayServer,
                peerId = peerId,
                licenceKey = key,
                preCoordinatedUuid = uuid,
            )
        } catch (e: Exception) {
            error("Couldn't connect through the server: ${e.message}")
        }
        return Opened(t, peerSignPk, TransportKind.RELAY)
    }
}
