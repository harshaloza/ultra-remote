package net.ultraremote.app.domain.model

/** A remote peer the user has connected to, shown under "Recent connections". */
data class RecentConnection(
    val partnerId: String,
    val alias: String = "",
    val lastConnectedEpochMs: Long = 0L,
    val favourite: Boolean = false,
    /** The network address that wakes the PC, or blank if not known. */
    val wakeAddress: String = "",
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
    CODE_NEEDED,        // the password was right; the PC also wants its two-factor code
    CONNECTED,
    RECONNECTING,       // a running session lost its connection and is being brought back
    DISCONNECTED,
    FAILED,
}

/** A voice call with the person at the PC. */
enum class CallState { NONE, RINGING, TALKING }

/** One of the PC's screens. */
data class RemoteDisplay(val width: Int, val height: Int)

/** What to give up when the network can't carry everything. */
enum class PictureQuality { SHARP, BALANCED, FAST }

data class SessionStatus(
    val state: SessionState = SessionState.IDLE,
    val transport: TransportKind = TransportKind.NONE,
    val message: String = "",
    /** The connection failed because the PC didn't accept the password. */
    val wrongPassword: Boolean = false,
    /** The two-factor code was sent and the PC hasn't answered yet. */
    val checkingCode: Boolean = false,
    val remoteWidth: Int = 0,
    val remoteHeight: Int = 0,
    /** True once the first video frame is on screen. */
    val videoShown: Boolean = false,
    /** False when the PC's settings don't allow mouse and keyboard control. */
    val controlAllowed: Boolean = true,
    /** False when the PC's settings don't allow sending its sound. */
    val soundAllowed: Boolean = true,
    val restartAllowed: Boolean = true,
    val filesAllowed: Boolean = true,
    val recordingAllowed: Boolean = true,
    val privacyAllowed: Boolean = true,
    /** The PC can cover its screens so that nobody there sees what we do. */
    val privacySupported: Boolean = false,
    /** The PC can run a command line for us; whether it allows that, it says only when asked for one. */
    val commandLineSupported: Boolean = false,
    /** The PC confirmed that the cover is on. */
    val privacyOn: Boolean = false,
    /** The PC runs our own program, which shows our arrow there and can glow around its screen. */
    val borderSupported: Boolean = false,
    val borderAllowed: Boolean = false,
    val borderOn: Boolean = false,
    /** Our arrow shows on both sides, not only here. Needs [borderSupported], too. */
    val arrowOnPc: Boolean = false,
    val call: CallState = CallState.NONE,
    /** When talking began, on the clock that counts since the phone started. */
    val callSince: Long? = null,
    /** The person at the PC hears silence. */
    val microphoneOff: Boolean = false,
    /** Windows ignores all our clicks and keys while an administrator's window is in front. */
    val adminWindowInFront: Boolean = false,
    /** Windows is asking on the PC whether a program may make changes. */
    val adminQuestionOpen: Boolean = false,
    /** The PC's own name. */
    val hostName: String = "",
    val displays: List<RemoteDisplay> = emptyList(),
    val currentDisplay: Int = 0,
    /** The sizes the shown screen can have. Empty when the PC doesn't say. */
    val sizes: List<ScreenSize> = emptyList(),
    /** Its size before anyone changed it from afar. */
    val normalSize: ScreenSize? = null,
    /**
     * True when the program runs on the PC as an installed service. Only then does Ctrl+Alt+Del work,
     * and can the Windows sign-in screen be seen and used from here.
     */
    val signInScreenReachable: Boolean = false,
    val quality: PictureQuality = PictureQuality.BALANCED,
)

/** What the user wants from a session, besides picture and control. */
data class SessionOptions(
    val sound: Boolean = false,
    val shareClipboard: Boolean = false,
    /** Glow around the PC's screen. */
    val border: Boolean = true,
    /** Our arrow as the PC's own pointer, too. */
    val arrowOnPc: Boolean = true,
)

/** Credentials entered on the connect screen. */
data class Credentials(
    val partnerId: String,
    val password: String,
)
