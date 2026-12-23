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

    @Volatile
    private var pendingPassword: String = ""

    /** Hand the typed password to the next session in memory only: never in a nav route or on disk. */
    fun offerPassword(password: String) { pendingPassword = password }

    /** Returns the offered password once, then forgets it. */
    fun takePassword(): String = pendingPassword.also { pendingPassword = "" }

    fun newSession(): SessionManager {
        val engine: ProtocolEngine = RustDeskProtocolEngine(rendezvousHost, serverKey, onMeteredNetwork)
        return SessionManager(engine)
    }
}
