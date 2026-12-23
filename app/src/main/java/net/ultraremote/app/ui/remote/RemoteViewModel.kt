package net.ultraremote.app.ui.remote

import android.app.Application
import android.net.Uri
import android.view.Surface
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.files.PhoneStorage
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.service.SessionService
import net.ultraremote.app.session.SessionManager

class RemoteViewModel(app: Application) : AndroidViewModel(app) {

    private val session: SessionManager = ConnectionManager.newSession()
    val status = session.status
    val mouse get() = session.mouse
    val keyboard get() = session.keyboard

    fun setVideoSurface(surface: Surface?) = session.setVideoSurface(surface)

    val copiedOnPc = session.copiedOnPc
    fun sendCopied(text: String) = session.sendCopied(text)

    private val _sound = MutableStateFlow(false)
    val sound = _sound.asStateFlow()

    fun setSound(on: Boolean) {
        _sound.value = on
        session.setSound(on)
    }

    fun showDisplay(index: Int) = session.showDisplay(index)
    fun setQuality(quality: PictureQuality) = session.setQuality(quality)
    fun taskManager() = session.taskManager()
    fun ctrlAltDel() = session.ctrlAltDel()
    fun lockPc() = session.lockPc()
    fun restartPc() = session.restartPc()

    val files = session.files
    val phoneStorage = PhoneStorage(app.contentResolver)

    /** Sends files the user chose to the PC's folder on screen. */
    fun sendFiles(uris: List<Uri>) {
        viewModelScope.launch(Dispatchers.IO) { uris.mapNotNull(phoneStorage::chosen).forEach { files.send(it) } }
    }

    fun sendFolder(tree: Uri) {
        viewModelScope.launch(Dispatchers.IO) { phoneStorage.chosenFolder(tree)?.let { files.send(it) } }
    }

    private var awayTimer: Job? = null

    /** The user switched to another app, or came back. A session left behind ends by itself, after running transfers. */
    fun setAway(away: Boolean) {
        session.setAway(away)
        awayTimer?.cancel()
        awayTimer = if (!away) null else viewModelScope.launch {
            delay(SessionService.AWAY_LIMIT_MINUTES * 60_000L)
            // A transfer that waits for an answer would wait forever.
            files.state.first { s -> !s.busy || s.transfers.any { it.state == TransferState.ASKING } }
            session.disconnect()
        }
    }

    private var started = false

    fun connect(partnerId: String, options: SessionOptions) {
        if (started) return // the screen can re-enter composition; connect only once
        started = true
        _sound.value = options.sound
        val password = ConnectionManager.takePassword()
        viewModelScope.launch {
            session.connect(Credentials(partnerId, password), options)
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
