package net.ultraremote.app.domain.model

/** A remote peer the user has connected to, shown under "Recent connections". */
data class RecentConnection(
    val partnerId: String,
    val alias: String = "",
    val lastConnectedEpochMs: Long = 0L,
)

/** How the live media/control channel reached the peer. Mirrors the brief's P2P + relay fallback. */
enum class TransportKind { NONE, DIRECT_P2P, RELAY }

/** Coarse connection lifecycle surfaced to the UI as a status line. */
enum class SessionState {
    IDLE,
    RESOLVING,          // contacting the rendezvous/ID server
    PUNCHING,           // attempting direct P2P hole-punch
    RELAY_FALLBACK,     // P2P failed, switching to relay
    AUTHENTICATING,     // sending credentials to the peer
    CONNECTED,
    DISCONNECTED,
    FAILED,
}

data class SessionStatus(
    val state: SessionState = SessionState.IDLE,
    val transport: TransportKind = TransportKind.NONE,
    val message: String = "",
    val remoteWidth: Int = 0,
    val remoteHeight: Int = 0,
    /** True once the first video frame is on screen. */
    val videoShown: Boolean = false,
    /** False when the PC's settings don't allow mouse and keyboard control. */
    val controlAllowed: Boolean = true,
    /** False when the PC's settings don't allow sending its sound. */
    val soundAllowed: Boolean = true,
)

/** What the user wants from a session, besides picture and control. */
data class SessionOptions(
    val sound: Boolean = false,
    val shareClipboard: Boolean = false,
)

/** Credentials entered on the connect screen. */
data class Credentials(
    val partnerId: String,
    val password: String,
)
