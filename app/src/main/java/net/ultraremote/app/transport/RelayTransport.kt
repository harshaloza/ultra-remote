package net.ultraremote.app.transport

/**
 * Relay transport. When direct P2P cannot be established (symmetric NATs, firewalls), both peers
 * connect to a relay server which forwards the encrypted stream. End-to-end encryption means the
 * relay sees only ciphertext.
 */
class RelayTransport : TcpTransport() {

    fun connectRelay(relayHost: String, relayPort: Int) = connect(relayHost, relayPort)
}
