package net.ultraremote.app.ui.remote

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionState
import net.ultraremote.app.chat.ChatWatch
import net.ultraremote.app.files.PhoneStorage
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.record.RecordingEnd
import net.ultraremote.app.service.ChatNotification
import net.ultraremote.app.service.SessionService
import net.ultraremote.app.session.SessionManager
import net.ultraremote.app.sound.CallAudio
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Something to tell the user. @param saved what it is about, when Android can open it. @param chat it is a message from the PC. */
class Notice(val text: String, val saved: Uri? = null, val chat: Boolean = false)

class RemoteViewModel(app: Application) : AndroidViewModel(app) {

    private val session: SessionManager = ConnectionManager.newSession()
    val status = session.status
    val mouse get() = session.mouse
    val keyboard get() = session.keyboard
    val physicalKeyboard get() = session.physicalKeyboard

    fun setVideoSurface(surface: Surface?) = session.setVideoSurface(surface)

    val copiedOnPc = session.copiedOnPc
    suspend fun sendCopied(copied: Copied) = session.sendCopied(copied)

    private val _sound = MutableStateFlow(false)
    val sound = _sound.asStateFlow()

    fun setSound(on: Boolean) {
        _sound.value = on
        session.setSound(on)
    }

    fun showDisplay(index: Int) = session.showDisplay(index)

    private var resizing: Job? = null

    fun setScreenSize(size: ScreenSize) {
        resizing?.cancel()
        resizing = viewModelScope.launch {
            session.setScreenSize(size)
            // The PC says nothing when it can't.
            val done = withTimeoutOrNull(8_000) { status.first { it.remoteWidth == size.width && it.remoteHeight == size.height } }
            if (done == null && status.value.state == SessionState.CONNECTED) tell(Notice("The PC didn't change to $size"))
        }
    }

    fun setBorder(on: Boolean) = session.setBorder(on)
    fun setArrowOnPc(on: Boolean) = session.setArrowOnPc(on)

    private var covering: Job? = null

    fun setPrivacy(on: Boolean) {
        tell(Notice(if (on) "Covering the PC's screen…" else "Uncovering the PC's screen…"))
        session.setPrivacy(on)
        covering?.cancel()
        covering = viewModelScope.launch {
            delay(12_000)
            tell(Notice("The PC didn't answer. Its screen may ${if (on) "still be seen" else "still be covered"}."))
        }
    }

    fun call() = session.call()
    fun hangUp() = session.hangUp()
    fun setMicrophoneOff(off: Boolean) = session.setMicrophoneOff(off)
    private val callAudio = CallAudio(app)

    fun setQuality(quality: PictureQuality) = session.setQuality(quality)
    fun taskManager() = session.taskManager()
    fun ctrlAltDel() = session.ctrlAltDel()
    fun lockPc() = session.lockPc()
    fun restartPc() = session.restartPc()

    val commandLine = session.commandLine
    val commandKeyboard get() = session.commandKeyboard

    val files = session.files
    val phoneStorage = PhoneStorage(app.contentResolver)

    /** Sends files the user chose to the PC's folder on screen. */
    fun sendFiles(uris: List<Uri>) {
        viewModelScope.launch(Dispatchers.IO) { uris.mapNotNull(phoneStorage::chosen).forEach { files.send(it) } }
    }

    fun sendFolder(tree: Uri) {
        viewModelScope.launch(Dispatchers.IO) { phoneStorage.chosenFolder(tree)?.let { files.send(it) } }
    }

    private val _notices = Channel<Notice>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()
    private val main = Handler(Looper.getMainLooper())
    /** The session's screen is going away, and can't tell the user anything any more. */
    @Volatile private var leaving = false

    fun tell(notice: Notice) {
        if (leaving) main.post { Toast.makeText(getApplication(), notice.text, Toast.LENGTH_LONG).show() }
        else _notices.trySend(notice)
    }

    private fun pcName() = status.value.hostName.ifBlank { "PC" }

    private fun nameNow(ending: String) =
        "${pcName()} ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.ROOT).format(Date())}.$ending"

    private var taken: Bitmap? = null

    /** @param askPlace Android 9 and older: asks where to save it, for [saveScreenshot]. */
    fun screenshot(askPlace: (name: String) -> Unit) = session.screenshot { picture ->
        val name = nameNow("png")
        when {
            picture == null -> tell(Notice("There is no picture to save yet"))
            Build.VERSION.SDK_INT >= 29 -> save(picture, phoneStorage.inGallery(name))
            else -> main.post { taken = picture; askPlace(name) }
        }
    }

    fun saveScreenshot(place: Uri?) {
        val picture = taken ?: return
        taken = null
        if (place != null) save(picture, phoneStorage.at(place))
    }

    private fun save(picture: Bitmap, to: SaveTarget) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                to.open().use { check(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) { "can't save on this phone" } }
                to.keep()
                tell(Notice("Screenshot saved", to.uri))
            } catch (e: Exception) {
                runCatching { to.discard() }
                tell(Notice("Screenshot not saved: ${e.message ?: "can't save on this phone"}"))
            }
        }
    }

    val recording = session.recording
    fun stopRecording() = session.stopRecording()

    fun recordingName() = nameNow("webm")

    /** @param place Android 9 and older: where the user wants it. There is only one, so for one file. */
    fun startRecording(place: Uri? = null) {
        var left = place
        session.startRecording(
            newFile = { if (Build.VERSION.SDK_INT >= 29) phoneStorage.inGallery(recordingName()) else left?.let(phoneStorage::at).also { left = null } },
            onEnd = { tell(recordingNews(it)) },
        )
    }

    val chat = session.chat
    fun say(text: String) = session.say(text)

    private val chatWatch = ChatWatch(
        show = { tell(Notice("${pcName()}: ${it.text}", chat = true)) },
        notify = { ChatNotification.show(getApplication(), status.value.hostName, it.text) },
        clearNotification = { ChatNotification.clear(getApplication()) },
    )
    val unreadChat = chatWatch.unread
    fun setChatOpen(open: Boolean) = chatWatch.setOpen(open)

    init {
        viewModelScope.launch { chat.collect(chatWatch::update) }
        viewModelScope.launch { session.callNews.collect { tell(Notice(it)) } }
        viewModelScope.launch { status.collect { callAudio.set(it.call == CallState.TALKING) } }
        viewModelScope.launch {
            session.privacyNews.collect {
                covering?.cancel()
                tell(Notice(it))
            }
        }
    }

    private var awayTimer: Job? = null

    /** The user switched to another app, or came back. A session left behind ends by itself, after running transfers. */
    fun setAway(away: Boolean) {
        session.setAway(away)
        chatWatch.setAway(away)
        awayTimer?.cancel()
        awayTimer = if (!away) null else viewModelScope.launch {
            delay(SessionService.AWAY_LIMIT_MINUTES * 60_000L)
            // A transfer that waits for an answer would wait forever.
            files.state.first { s -> !s.busy || s.transfers.any { it.state == TransferState.ASKING } }
            status.first { it.call == CallState.NONE }
            session.disconnect()
        }
    }

    private var started = false

    fun connect(partnerId: String, options: SessionOptions) {
        if (started) return // the screen can re-enter composition; connect only once
        started = true
        _sound.value = options.sound
        val offered = ConnectionManager.takePassword()
        viewModelScope.launch {
            // Being asked for a two-factor code also means that the password was right.
            val end = status.first { it.state in ANSWERED }
            if (end.wrongPassword) offered.onVerdict(false)
            else if (end.state == SessionState.CONNECTED || end.state == SessionState.CODE_NEEDED) offered.onVerdict(true)
        }
        viewModelScope.launch {
            session.connect(Credentials(partnerId, offered.password), options)
        }
    }

    fun sendCode(code: String) = session.sendCode(code)

    fun disconnect() {
        leaving = true
        viewModelScope.launch { session.disconnect() }
    }

    override fun onCleared() {
        leaving = true
        ChatNotification.clear(getApplication())
        callAudio.set(false)
        // viewModelScope is already cancelled here, so the socket must be closed from another scope.
        CoroutineScope(Dispatchers.IO).launch { session.disconnect() }
        super.onCleared()
    }
}

private val ANSWERED = setOf(SessionState.CONNECTED, SessionState.CODE_NEEDED, SessionState.FAILED, SessionState.DISCONNECTED)

fun recordingNews(end: RecordingEnd): Notice {
    val saved = when (end.files.size) {
        0 -> null
        1 -> "Recording saved"
        else -> "Recording saved as ${end.files.size} videos, because the PC's screen changed size"
    }
    val text = when {
        end.problem == null -> saved ?: "Nothing was recorded"
        saved == null -> "Couldn't record: ${end.problem}"
        else -> "Recording stopped: ${end.problem}. What was recorded is saved."
    }
    return Notice(text, end.files.lastOrNull()?.uri)
}
