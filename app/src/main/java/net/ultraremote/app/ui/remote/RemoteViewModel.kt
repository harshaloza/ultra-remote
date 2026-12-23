package net.ultraremote.app.ui.remote

import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.session.SessionManager

class RemoteViewModel : ViewModel() {

    private val session: SessionManager = ConnectionManager.newSession()
    val status = session.status
    val mouse get() = session.mouse
    val keyboard get() = session.keyboard

    fun setVideoSurface(surface: Surface?) = session.setVideoSurface(surface)

    private var started = false

    fun connect(partnerId: String) {
        if (started) return // the screen can re-enter composition; connect only once
        started = true
        val password = ConnectionManager.takePassword()
        viewModelScope.launch {
            session.connect(Credentials(partnerId, password))
        }
    }

    fun disconnect() {
        viewModelScope.launch { session.disconnect() }
    }

    override fun onCleared() {
        // viewModelScope is already cancelled here, so the socket must be closed from another scope.
        CoroutineScope(Dispatchers.IO).launch { session.disconnect() }
        super.onCleared()
    }
}
