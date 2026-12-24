package net.ultraremote.app.connection

import net.ultraremote.app.protocol.ProtocolEngine
import net.ultraremote.app.protocol.rustdesk.RustDeskProtocolEngine
import net.ultraremote.app.session.SessionManager

/**
 * Factory/registry that wires a concrete [ProtocolEngine] into a [SessionManager].
 * Swapping protocols (e.g. an official UltraViewer API, were one granted) happens only here.
 */
object ConnectionManager {

    @Volatile
    var rendezvousHost: String = RustDeskProtocolEngine.DEFAULT_RENDEZVOUS

    /** The server key (base64), required by a self-hosted hbbs started with a key. Empty = public. */
    @Volatile
    var serverKey: String = ""

    /** Set by the app at start; tells a new session whether the phone is on mobile data. */
    @Volatile
    var onMeteredNetwork: () -> Boolean = { false }

    /** @param onVerdict called once if the PC says whether the password is right. */
    class OfferedPassword(val password: String, val onVerdict: (right: Boolean) -> Unit)

    private val nothing = OfferedPassword("") {}

    @Volatile
    private var pendingPassword = nothing

    /** Hand the password to the next session in memory only: never in a nav route or on disk. */
    fun offerPassword(password: String, onVerdict: (right: Boolean) -> Unit = {}) {
        pendingPassword = OfferedPassword(password, onVerdict)
    }

    /** Returns the offered password once, then forgets it. */
    fun takePassword(): OfferedPassword = pendingPassword.also { pendingPassword = nothing }

    fun newSession(): SessionManager {
        val engine: ProtocolEngine = RustDeskProtocolEngine(rendezvousHost, serverKey, onMeteredNetwork)
        return SessionManager(engine)
    }
}
