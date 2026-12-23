package net.ultraremote.app.protocol

import android.view.Surface
import kotlinx.coroutines.flow.StateFlow
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.input.InputEvent

/**
 * Abstraction over a remote-desktop protocol implementation. The UI, SessionManager and
 * ConnectionManager depend only on this interface, so the concrete protocol (RustDesk today,
 * potentially an official UltraViewer API later) can be swapped without touching anything above.
 */
interface ProtocolEngine {

    /** Observable connection lifecycle for the status line. */
    val status: StateFlow<SessionStatus>

    /** Where to draw the remote screen; null when the view goes away. */
    fun setVideoSurface(surface: Surface?)

    /** Begin a session: resolve via rendezvous, attempt P2P, fall back to relay, authenticate. */
    suspend fun connect(credentials: Credentials)

    /** Called when the pointer is moved at the PC, in pixels of the shown screen. */
    fun setPointerListener(listener: (x: Int, y: Int) -> Unit)

    /** Queue a mouse/keyboard event for the peer. Never blocks; order is kept. */
    fun sendInput(event: InputEvent)

    /** Tear down the session and release transports/codecs. */
    suspend fun disconnect()
}
