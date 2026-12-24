package net.ultraremote.app.protocol.rustdesk

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Surface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import net.ultraremote.app.chat.Chat
import net.ultraremote.app.chat.ChatLine
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionState
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.proto.IdPk
import net.ultraremote.app.protocol.ProtocolEngine
import net.ultraremote.app.record.RecordingEnd
import net.ultraremote.app.record.ScreenRecorder
import net.ultraremote.app.screen.VideoRenderer
import net.ultraremote.app.sound.SoundPlayer
import net.ultraremote.app.transport.Transport
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * RustDesk-compatible protocol engine.
 *
 * Phase 2 wires the real pipeline end to end: rendezvous `PunchHoleRequest`/`PunchHoleResponse`
 * exchange against the generated schema, AddrMangle address decoding, a direct P2P socket, and the
 * NaCl secure handshake + hashed-password login ([RustDeskSession]). It reports CONNECTED only on a
 * real `login_response{peer_info}` from the peer — never optimistically.
 */
class RustDeskProtocolEngine(
    rendezvousHost: String = DEFAULT_RENDEZVOUS,
    serverKey: String = "",
    /** Checked at login: is the phone on mobile data (or another metered network)? */
    private val onMeteredNetwork: () -> Boolean = { false },
) : ProtocolEngine {

    private val connector = PeerConnector(rendezvousHost, effectiveKey(rendezvousHost, serverKey))

    private val _status = MutableStateFlow(SessionStatus())
    override val status: StateFlow<SessionStatus> = _status.asStateFlow()

    @Volatile private var session: RustDeskSession? = null
    @Volatile private var transport: Transport? = null
    /** An engine serves one session; once closed, late events must not overwrite the status. */
    @Volatile private var closed = false

    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val video = VideoRenderer(
        // Called with the renderer's lock held or on the UI thread, so do the network send elsewhere.
        requestKeyFrame = { io.launch { session?.refreshVideo() } },
        onVideoSize = { w, h ->
            _status.update {
                if (it.state == SessionState.CONNECTED) it.copy(remoteWidth = w, remoteHeight = h, videoShown = true) else it
            }
        },
    )

    @Volatile private var origin = RustDeskSession.Event.DisplayOrigin(0, 0)
    @Volatile private var pointerListener: (Int, Int) -> Unit = { _, _ -> }

    override fun setPointerListener(listener: (x: Int, y: Int) -> Unit) {
        pointerListener = listener
    }

    /** Input comes from the UI thread; one consumer sends it off that thread and in order. */
    private val input = Channel<InputEvent>(Channel.UNLIMITED)

    init {
        io.launch {
            for (first in input) {
                var event = first
                // On a slow link only the newest of several waiting moves matters.
                while (event is InputEvent.MouseMove) {
                    val next = input.tryReceive().getOrNull() ?: break
                    if (next !is InputEvent.MouseMove) send(event)
                    event = next
                }
                send(event)
            }
        }
    }

    private fun send(event: InputEvent) {
        session?.sendInput(InputMapper.toMessage(event, origin.x, origin.y))
    }

    override fun setVideoSurface(surface: Surface?) = video.setSurface(surface)

    private fun showing(ev: RustDeskSession.Event.DisplayShown) {
        val old = _status.value
        _status.update {
            // No size yet for a screen just plugged in: keep the old one until its first frame.
            if (ev.width <= 0 || ev.height <= 0) it.copy(currentDisplay = ev.index)
            else it.copy(currentDisplay = ev.index, remoteWidth = ev.width, remoteHeight = ev.height)
        }
        if (old.currentDisplay != ev.index) video.restart()
    }

    override fun showDisplay(index: Int) {
        io.launch { session?.showDisplay(index) }
    }

    override fun setQuality(quality: PictureQuality) {
        _status.update { it.copy(quality = quality) }
        io.launch { session?.setQuality(_status.value.quality) }
    }

    override fun restartPc() {
        io.launch { session?.restartPc() }
    }

    @Volatile private var away = false

    override fun setAway(value: Boolean) {
        away = value
        updateAway()
    }

    /** A recording needs the whole picture, also while nobody is looking at it. */
    private fun updateAway() {
        io.launch { session?.setAway(away && !recorder.active) }
    }

    override fun screenshot(onDone: (Bitmap?) -> Unit) = video.screenshot(onDone)

    private val recorder = ScreenRecorder(SystemClock::elapsedRealtime)
    override val recording = recorder.state
    @Volatile private var soundChannels = 2

    override fun startRecording(newFile: () -> SaveTarget?, onEnd: (RecordingEnd) -> Unit) {
        val now = _status.value
        if (now.state != SessionState.CONNECTED || !now.recordingAllowed || recorder.active) return
        recorder.start(if (now.soundAllowed) soundChannels else 0, newFile) { end ->
            // It may have stopped by itself. A session that is over has nobody left to tell.
            io.launch { session?.setRecording(recorder.active) }
            updateAway()
            onEnd(end)
        }
        updateAway()
        io.launch {
            session?.setRecording(true)
            delay(WHOLE_PICTURE_MS)
            // A PC that didn't start the video again by itself.
            if (recorder.waiting) session?.refreshVideo()
        }
    }

    override fun stopRecording() = recorder.stop()

    private val conversation = Chat()
    override val chat = conversation.lines
    /** One consumer, so messages leave in the order they were written. */
    private val toSay = Channel<ChatLine>(Channel.UNLIMITED)

    init {
        io.launch { for (line in toSay) if (session?.say(line.text) != true) conversation.failed(line.id) }
    }

    override fun say(text: String) {
        conversation.add(fromPc = false, text)?.let { toSay.trySend(it) }
    }

    private val copied = Channel<String>(Channel.CONFLATED)
    override val copiedOnPc = copied.receiveAsFlow()

    override fun sendCopied(text: String) {
        io.launch { session?.sendCopied(text) }
    }

    @Volatile private var options = SessionOptions()
    @Volatile private var sound: SoundPlayer? = null

    override fun setSound(on: Boolean) {
        options = options.copy(sound = on)
        if (!on) sound?.clear()
        // Reads the wish when it runs, so quick taps can't leave the PC with an older one.
        io.launch { session?.setSound(options.sound) }
    }

    override suspend fun connect(credentials: Credentials, options: SessionOptions) = withContext(Dispatchers.IO) {
        this@RustDeskProtocolEngine.options = options
        connectTo(credentials.copy(partnerId = credentials.partnerId.filterNot(Char::isWhitespace)))
    }

    private fun connectTo(credentials: Credentials) {
        if (credentials.partnerId.isBlank()) {
            _status.value = SessionStatus(SessionState.FAILED, message = "Enter the PC's ID")
            return
        }

        val opened = try {
            connector.open(credentials.partnerId) { state, kind, message -> _status.value = SessionStatus(state, kind, message) }
        } catch (e: Exception) {
            _status.value = SessionStatus(SessionState.FAILED, message = e.message ?: e.toString())
            return
        }
        if (adopt(opened.transport)) runSession(opened, credentials)
    }

    override fun sendCode(code: String) {
        val asked = _status.value
        if (asked.state != SessionState.CODE_NEEDED || asked.checkingCode) return
        _status.value = asked.copy(checkingCode = true)
        io.launch { session?.sendCode(code) }
    }

    /** Take ownership of a freshly opened channel, unless the user already disconnected. */
    private fun adopt(t: Transport): Boolean {
        transport = t
        if (closed) runCatching { t.close() }
        return !closed
    }

    private fun runSession(peer: PeerConnector.Opened, credentials: Credentials) {
        login = credentials
        val kind = peer.kind
        _status.value = SessionStatus(SessionState.AUTHENTICATING, kind, "Signing in…")
        val slow = onMeteredNetwork()
        android.util.Log.i("UltraRemoteSession", "metered network: $slow")
        val s = RustDeskSession(
            transport = peer.transport,
            peerSignPk = peer.peerSignPk,
            peerId = credentials.partnerId,
            myId = MY_ID,
            myName = myName,
            slowNetwork = slow,
            options = options,
            sessionId = sessionId,
        )
        val player = SoundPlayer(slow)
        sound = player
        if (closed) player.release()
        session = s
        s.run(credentials.password.toByteArray(Charsets.UTF_8)) { ev ->
            if (ev !is RustDeskSession.Event.VideoFrame && ev !is RustDeskSession.Event.Pointer && ev !is RustDeskSession.Event.Sound) android.util.Log.i("UltraRemoteSession", "event: $ev")
            if (!closed) when (ev) {
                is RustDeskSession.Event.Secured ->
                    _status.value = _status.value.copy(message = ev.note)
                is RustDeskSession.Event.CodeNeeded ->
                    _status.value = SessionStatus(SessionState.CODE_NEEDED, kind, ev.problem.orEmpty())
                is RustDeskSession.Event.LoggedIn ->
                    _status.value = SessionStatus(
                        SessionState.CONNECTED, kind,
                        message = ev.host, remoteWidth = ev.width, remoteHeight = ev.height,
                        hostName = ev.host, signInScreenReachable = ev.signInScreenReachable,
                        quality = if (slow) PictureQuality.FAST else PictureQuality.BALANCED,
                    )
                is RustDeskSession.Event.VideoFrame ->
                    if (ev.codec == RustDeskSession.Codec.VP9) {
                        recorder.picture(ev.data, ev.key)
                        val st = _status.value
                        video.submit(ev.data, ev.key, st.remoteWidth, st.remoteHeight)
                    }
                is RustDeskSession.Event.DisplayOrigin -> origin = ev
                is RustDeskSession.Event.Pointer -> pointerListener(ev.x - origin.x, ev.y - origin.y)
                is RustDeskSession.Event.ControlAllowed ->
                    _status.update { it.copy(controlAllowed = ev.allowed) }
                is RustDeskSession.Event.Displays -> _status.update { it.copy(displays = ev.all) }
                is RustDeskSession.Event.DisplayShown -> showing(ev)
                is RustDeskSession.Event.AdminWindowInFront ->
                    _status.update { it.copy(adminWindowInFront = ev.inFront) }
                is RustDeskSession.Event.AdminQuestionOpen ->
                    _status.update { it.copy(adminQuestionOpen = ev.open) }
                is RustDeskSession.Event.FilesAllowed ->
                    _status.update { it.copy(filesAllowed = ev.allowed) }
                is RustDeskSession.Event.RestartAllowed ->
                    _status.update { it.copy(restartAllowed = ev.allowed) }
                is RustDeskSession.Event.RecordingAllowed -> {
                    _status.update { it.copy(recordingAllowed = ev.allowed) }
                    if (!ev.allowed) recorder.stop("the PC doesn't allow recording")
                }
                is RustDeskSession.Event.SoundAllowed ->
                    _status.update { it.copy(soundAllowed = ev.allowed) }
                is RustDeskSession.Event.SoundFormat -> {
                    if (ev.channels in 1..2) soundChannels = ev.channels
                    player.setFormat(ev.sampleRate, ev.channels)
                }
                is RustDeskSession.Event.Sound -> if (options.sound) {
                    recorder.sound(ev.packet)
                    player.submit(ev.packet)
                }
                is RustDeskSession.Event.Said -> conversation.add(fromPc = true, ev.text)
                is RustDeskSession.Event.Copied -> copied.trySend(ev.text)
                is RustDeskSession.Event.Rejected ->
                    _status.value = SessionStatus(
                        SessionState.FAILED, message = "The PC refused the connection: ${ev.reason}",
                        wrongPassword = ev.reason == "Wrong Password", // LOGIN_MSG_PASSWORD_WRONG in src/client.rs
                    )
                is RustDeskSession.Event.Error ->
                    _status.value = SessionStatus(SessionState.FAILED, message = ev.reason)
            }
        }
        player.release()
        recorder.stop()
        files.close()
        login = null
    }

    private val myName = android.os.Build.MODEL ?: "Ultra Remote"
    private val sessionId = Random.nextLong()
    /** Kept in memory while the session runs, because the connection for files has to log in too. */
    @Volatile private var login: Credentials? = null

    override val files: RemoteFiles = RustDeskFiles(::openFileLink) {
        shelves.getOrPut(login?.partnerId.orEmpty()) { RustDeskFiles.Shelf() }
    }

    private fun openFileLink(): FileLink {
        val c = checkNotNull(login) { "the session has ended" }
        val peer = connector.open(c.partnerId)
        return SecureFileLink.open(peer.transport, peer.peerSignPk, c.password.toByteArray(Charsets.UTF_8)) { hashed ->
            RustDeskSession.buildFileLogin(c.partnerId, hashed, MY_ID, myName, sessionId)
        }
    }

    override fun sendInput(event: InputEvent) {
        if (_status.value.state == SessionState.CONNECTED) input.trySend(event)
    }

    override suspend fun disconnect() {
        closed = true
        recorder.stop()
        files.close()
        login = null
        io.cancel()
        video.release()
        sound?.release()
        runCatching { transport?.close() }
        transport = null
        session = null
        _status.value = SessionStatus(SessionState.DISCONNECTED)
    }

    companion object {
        /** Interrupted copies by PC, kept while the app runs. */
        private val shelves = ConcurrentHashMap<String, RustDeskFiles.Shelf>()
        private const val WHOLE_PICTURE_MS = 2_000L
        private const val MY_ID = "ultra-remote-android"
        const val DEFAULT_RENDEZVOUS = "rs-ny.rustdesk.com"

        /** RustDesk's published public key (hbb_common config.rs RS_PUB_KEY); it only verifies signatures. */
        private const val PUBLIC_SERVER_KEY = "OeVuKk5nlHiXp+APNn0Y3pC1Iwpwn44JGqrQCsWqmBw="

        fun effectiveKey(host: String, key: String): String =
            key.ifBlank { if (host == DEFAULT_RENDEZVOUS) PUBLIC_SERVER_KEY else "" }

        /** The signed key must be for the ID we asked for, or a server could hand us another PC. */
        fun peerKeyFrom(idPk: IdPk, partnerId: String): ByteArray {
            check(idPk.id == partnerId) { "the server answered for a different ID" }
            return idPk.pk.toByteArray()
        }
    }
}
