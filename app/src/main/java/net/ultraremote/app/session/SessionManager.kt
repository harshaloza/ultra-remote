package net.ultraremote.app.session

import android.view.Surface
import kotlinx.coroutines.flow.StateFlow
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.input.KeyboardController
import net.ultraremote.app.input.MouseController
import net.ultraremote.app.protocol.ProtocolEngine

/**
 * Owns the lifetime of one remote session and exposes input controllers to the UI.
 * The UI holds a SessionManager, never a ProtocolEngine directly.
 */
class SessionManager(private val engine: ProtocolEngine) {

    val status: StateFlow<SessionStatus> = engine.status

    val mouse = MouseController { engine.sendInput(it) }
    val keyboard = KeyboardController { engine.sendInput(it) }

    init {
        engine.setPointerListener(mouse::hostMoved)
    }

    fun setVideoSurface(surface: Surface?) = engine.setVideoSurface(surface)

    suspend fun connect(credentials: Credentials) = engine.connect(credentials)

    suspend fun disconnect() = engine.disconnect()
}
