package net.ultraremote.app.connection

import net.ultraremote.app.protocol.ProtocolEngine
import net.ultraremote.app.protocol.pc.PcProtocolEngine
import net.ultraremote.app.session.SessionManager
import net.ultraremote.app.transport.WebAddress

/**
 * Factory/registry that wires a concrete [ProtocolEngine] into a [SessionManager].
 * Swapping protocols (e.g. another kind of host) happens only here.
 */
object ConnectionManager {

    /** The user's own server. There is no built-in one. */
    @Volatile
    var rendezvousHost: String = ""

    /** The server's public key (base64). Without it nobody could tell the right PC from a wrong one. */
    @Volatile
    var serverKey: String = ""

    /** The same server from anywhere, without Tailscale on this phone. Null if the PC has not set that up. */
    @Volatile
    var web: WebAddress? = null

    val serverSet: Boolean get() = rendezvousHost.isNotBlank() && serverKey.isNotBlank()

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
        val engine: ProtocolEngine = PcProtocolEngine(rendezvousHost, serverKey, web, onMeteredNetwork)
        return SessionManager(engine)
    }
}
