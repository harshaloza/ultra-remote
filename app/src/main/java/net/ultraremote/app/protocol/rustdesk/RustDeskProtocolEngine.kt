package net.ultraremote.app.protocol.rustdesk

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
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
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionState
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.domain.model.TransportKind
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.proto.LoginRequest
import net.ultraremote.app.terminal.CommandLine
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.proto.IdPk
import net.ultraremote.app.protocol.ProtocolEngine
import net.ultraremote.app.record.RecordingEnd
import net.ultraremote.app.record.ScreenRecorder
import net.ultraremote.app.screen.VideoRenderer
import net.ultraremote.app.sound.Microphone
import net.ultraremote.app.sound.PhoneMicrophone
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
    private val newChannel: () -> SecureChannel = { RustDeskSecureChannel() },
    private val openPeer: (peerId: String, stage: (SessionState, TransportKind, String) -> Unit) -> PeerConnector.Opened =
        PeerConnector(rendezvousHost, effectiveKey(rendezvousHost, serverKey)).let { { id, stage -> it.open(id, stage) } },
    clock: () -> Long = SystemClock::elapsedRealtime,
    newMicrophone: () -> Microphone = ::PhoneMicrophone,
) : ProtocolEngine {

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
            val known = ev.width > 0 && ev.height > 0
            it.copy(
                currentDisplay = ev.index, sizes = ev.sizes, normalSize = ev.normal,
                remoteWidth = if (known) ev.width else it.remoteWidth, remoteHeight = if (known) ev.height else it.remoteHeight,
            )
        }
        val new = _status.value
        // The decoder is set up for one size.
        if (old.currentDisplay != new.currentDisplay || old.remoteWidth != new.remoteWidth || old.remoteHeight != new.remoteHeight) video.restart()
    }

    override fun showDisplay(index: Int) {
        io.launch { session?.showDisplay(index) }
    }

    /** The size the user gave a screen in this session, and which screen. */
    @Volatile private var chosenSize: Pair<Int, ScreenSize>? = null

    override fun setScreenSize(size: ScreenSize) {
        val st = _status.value
        val index = st.currentDisplay
        chosenSize = if (size == st.normalSize) null else index to size
        io.launch { session?.setScreenSize(index, size) }
    }

    /** What the user chose in this session; null leaves it to the network. */
    @Volatile private var chosenQuality: PictureQuality? = null

    override fun setQuality(quality: PictureQuality) {
        chosenQuality = quality
        _status.update { it.copy(quality = quality) }
        io.launch { session?.setQuality(_status.value.quality) }
    }

    override fun setBorder(on: Boolean) {
        options = options.copy(border = on)
        _status.update { it.copy(borderOn = on) }
        io.launch { session?.setBorder(options.border) }
    }

    override fun setArrowOnPc(on: Boolean) {
        options = options.copy(arrowOnPc = on)
        _status.update { it.copy(arrowOnPc = on) }
        io.launch { session?.setArrowOnPc(options.arrowOnPc) }
    }

    @Volatile private var privacyWanted = false
    private val privacyWords = Channel<String>(Channel.BUFFERED)
    override val privacyNews = privacyWords.receiveAsFlow()

    override fun setPrivacy(on: Boolean) {
        privacyWanted = on
        io.launch { session?.setPrivacy(on) }
    }

    @Volatile private var restartedAt: Long? = null

    /** It takes a while and changes the one-time password, so coming back is up to the user. */
    private fun pcRestarts() = restartedAt.let { it != null && now() - it < RESTART_MS }

    override fun restartPc() {
        restartedAt = now()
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

    private val copied = Channel<Copied>(Channel.CONFLATED)
    override val copiedOnPc = copied.receiveAsFlow()

    override suspend fun sendCopied(copied: Copied): Boolean = withContext(Dispatchers.IO) { session?.sendCopied(copied) == true }

    @Volatile private var options = SessionOptions()
    @Volatile private var sound: SoundPlayer? = null

    override fun setSound(on: Boolean) {
        options = options.copy(sound = on)
        if (!on) sound?.clear()
        // Reads the wish when it runs, so quick taps can't leave the PC with an older one.
        io.launch { session?.setSound(options.sound || talking) }
    }

    private val callWords = Channel<String>(Channel.BUFFERED)
    override val callNews = callWords.receiveAsFlow()
    @Volatile private var talking = false
    private val voiceCall = VoiceCall(io, newMicrophone, ::callIs, { callWords.trySend(it) })

    private fun callIs(state: CallState) {
        val was = talking
        talking = state == CallState.TALKING
        if (talking != was) {
            // With its sound switched off, the PC would neither play our voice nor send its microphone.
            if (!options.sound) session?.setSound(talking)
            sound?.clear()
            sound?.setCall(talking)
        }
        _status.update { it.copy(call = state, callSince = if (talking) SystemClock.elapsedRealtime() else null, microphoneOff = false) }
    }

    override fun call() {
        io.launch { if (_status.value.state == SessionState.CONNECTED) session?.let(voiceCall::call) }
    }

    override fun hangUp() {
        io.launch { voiceCall.end() }
    }

    override fun setMicrophoneOff(off: Boolean) {
        _status.update { if (it.call == CallState.TALKING) it.copy(microphoneOff = off) else it }
        io.launch { voiceCall.setMicrophoneOff(_status.value.microphoneOff) }
    }

    override suspend fun connect(credentials: Credentials, options: SessionOptions) = withContext(Dispatchers.IO) {
        this@RustDeskProtocolEngine.options = options
        connectTo(credentials.copy(partnerId = credentials.partnerId.filterNot(Char::isWhitespace)))
    }

    private val now = clock
    private val comeback = Comeback(clock)
    /** The screen to go back to after the connection was lost. */
    private var screenBefore: Int? = null

    private suspend fun connectTo(credentials: Credentials) {
        if (credentials.partnerId.isBlank()) {
            _status.value = SessionStatus(SessionState.FAILED, message = "Enter the PC's ID")
            return
        }

        var opened = try {
            openPeer(credentials.partnerId) { state, kind, message -> _status.value = SessionStatus(state, kind, message) }
        } catch (e: Exception) {
            _status.value = SessionStatus(SessionState.FAILED, message = e.message ?: e.toString())
            return
        }
        login = credentials
        while (adopt(opened.transport)) {
            runSession(opened, credentials)
            opened = (if (comeback.underWay && _status.value.state == SessionState.RECONNECTING) comeBack(credentials) else null) ?: break
        }
        recorder.stop()
        files.close()
        pcCommandLine.finish()
        login = null
    }

    /** Tries to reach the PC again for a while. Gives null when that failed, or the user ended the session. */
    private suspend fun comeBack(credentials: Credentials): PeerConnector.Opened? {
        var problem = ""
        while (true) {
            delay(comeback.nextPause() ?: break)
            if (closed) return null
            try {
                return openPeer(credentials.partnerId) { _, _, _ -> }
            } catch (e: UntrustedPc) {
                problem = e.message.orEmpty()
                break
            } catch (e: Exception) {
                problem = e.message ?: e.toString()
                Log.i(TAG, "not back yet: $problem")
            }
        }
        finish("The connection was lost and couldn't be restored. $problem".trim())
        return null
    }

    private fun finish(message: String, wrongPassword: Boolean = false) {
        if (!closed) _status.value = SessionStatus(SessionState.FAILED, message = message, wrongPassword = wrongPassword)
    }

    /** The connection broke. Keeps the last picture on screen while a running session is brought back. */
    private fun connectionLost(reason: String) {
        val was = _status.value
        if (comeback.running && pcRestarts()) return finish("The PC is restarting. Connect again in a minute or two.")
        val again = comeback.running || (comeback.underWay && was.state != SessionState.CODE_NEEDED)
        if (!again) return finish(reason)
        if (comeback.running) {
            screenBefore = was.currentDisplay.takeIf { was.displays.size > 1 }
            if (recorder.active) recorder.stop("the connection was lost")
            fileCopier.connectionLost()
            pcCommandLine.connectionLost()
        }
        comeback.lost()
        if (was.state == SessionState.RECONNECTING) return
        val exposed = if (was.privacyOn) " The PC's screen may be visible until then." else ""
        _status.value = was.copy(state = SessionState.RECONNECTING, privacyOn = false, message = "The connection was lost. Connecting again…$exposed")
    }

    /** Puts things back the way they were before the connection was lost. */
    private fun restore(s: RustDeskSession) {
        chosenQuality?.let(s::setQuality)
        screenBefore?.let(s::showDisplay)
        // The PC puts the normal size back once it notices that nobody is connected any more.
        chosenSize?.let { (index, size) -> s.setScreenSize(index, size) }
        if (privacyWanted) s.setPrivacy(true)
        video.restart()
        updateAway()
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
        val kind = peer.kind
        val returning = comeback.underWay
        if (returning) peer.transport.setReadTimeout(Comeback.SILENCE_MS)
        else _status.value = SessionStatus(SessionState.AUTHENTICATING, kind, "Signing in…")
        val slow = onMeteredNetwork()
        Log.i(TAG, "metered network: $slow")
        val s = RustDeskSession(
            transport = peer.transport,
            peerSignPk = peer.peerSignPk,
            peerId = credentials.partnerId,
            myId = MY_ID,
            myName = myName,
            slowNetwork = slow,
            options = options,
            sessionId = sessionId,
            channel = newChannel(),
        )
        val player = SoundPlayer(slow)
        sound = player
        if (closed) player.release()
        // Clicks and keys meant for the moment the connection broke must not arrive now.
        while (input.tryReceive().isSuccess) Unit
        session = s
        // The PC tells what it doesn't allow before the login is through, and only then.
        var limits = SessionStatus()
        fun limit(change: (SessionStatus) -> SessionStatus) {
            limits = change(limits)
            _status.update(change)
        }
        s.run(credentials.password.toByteArray(Charsets.UTF_8)) { ev ->
            if (ev !is RustDeskSession.Event.VideoFrame && ev !is RustDeskSession.Event.Pointer && ev !is RustDeskSession.Event.Sound) Log.i(TAG, "event: $ev")
            if (!closed) when (ev) {
                is RustDeskSession.Event.Secured ->
                    if (!returning) _status.value = _status.value.copy(message = ev.note)
                is RustDeskSession.Event.CodeNeeded ->
                    _status.value = SessionStatus(SessionState.CODE_NEEDED, kind, ev.problem.orEmpty())
                is RustDeskSession.Event.LoggedIn -> {
                    comeback.signedIn()
                    peer.transport.setReadTimeout(Comeback.SILENCE_MS)
                    _status.value = limits.copy(
                        state = SessionState.CONNECTED, transport = kind,
                        message = ev.host, privacySupported = ev.privacySupported, commandLineSupported = ev.commandLineSupported,
                        borderSupported = ev.borderSupported, borderAllowed = ev.borderAllowed, borderOn = options.border, arrowOnPc = options.arrowOnPc, remoteWidth = ev.width, remoteHeight = ev.height,
                        hostName = ev.host, signInScreenReachable = ev.signInScreenReachable,
                        quality = chosenQuality ?: if (slow) PictureQuality.FAST else PictureQuality.BALANCED,
                    )
                    if (returning) restore(s)
                }
                is RustDeskSession.Event.VideoFrame ->
                    if (ev.codec == RustDeskSession.Codec.VP9) {
                        recorder.picture(ev.data, ev.key)
                        val st = _status.value
                        video.submit(ev.data, ev.key, st.remoteWidth, st.remoteHeight)
                    }
                is RustDeskSession.Event.DisplayOrigin -> origin = ev
                is RustDeskSession.Event.Pointer -> pointerListener(ev.x - origin.x, ev.y - origin.y)
                is RustDeskSession.Event.ControlAllowed -> limit { it.copy(controlAllowed = ev.allowed) }
                is RustDeskSession.Event.Displays -> _status.update { it.copy(displays = ev.all) }
                is RustDeskSession.Event.DisplayShown -> showing(ev)
                is RustDeskSession.Event.AdminWindowInFront ->
                    _status.update { it.copy(adminWindowInFront = ev.inFront) }
                is RustDeskSession.Event.AdminQuestionOpen ->
                    _status.update { it.copy(adminQuestionOpen = ev.open) }
                is RustDeskSession.Event.FilesAllowed -> limit { it.copy(filesAllowed = ev.allowed) }
                is RustDeskSession.Event.RestartAllowed -> limit { it.copy(restartAllowed = ev.allowed) }
                is RustDeskSession.Event.RecordingAllowed -> {
                    limit { it.copy(recordingAllowed = ev.allowed) }
                    if (!ev.allowed) recorder.stop("the PC doesn't allow recording")
                }
                is RustDeskSession.Event.SoundAllowed -> {
                    limit { it.copy(soundAllowed = ev.allowed) }
                    if (!ev.allowed) voiceCall.end("The call ended, because sound was switched off on the PC")
                }
                is RustDeskSession.Event.CallAnswered -> voiceCall.answered(ev.accepted, ev.askedAt)
                is RustDeskSession.Event.CallEndedByPc -> voiceCall.end("The call was ended at the PC", tellPc = false)
                is RustDeskSession.Event.PrivacyAllowed -> limit { it.copy(privacyAllowed = ev.allowed) }
                is RustDeskSession.Event.Privacy -> {
                    ev.news.on?.let { on ->
                        privacyWanted = on
                        _status.update { it.copy(privacyOn = on) }
                    }
                    privacyWords.trySend(ev.news.text)
                }
                is RustDeskSession.Event.SoundFormat -> {
                    if (ev.channels in 1..2 && !talking) soundChannels = ev.channels
                    player.setFormat(ev.sampleRate, ev.channels)
                }
                is RustDeskSession.Event.Sound -> if (options.sound || talking) {
                    // What people say in a call isn't recorded.
                    if (!talking) recorder.sound(ev.packet)
                    player.submit(ev.packet)
                }
                is RustDeskSession.Event.Said -> conversation.add(fromPc = true, ev.text)
                is RustDeskSession.Event.Copied -> copied.trySend(ev.what)
                is RustDeskSession.Event.Rejected ->
                    // LOGIN_MSG_PASSWORD_WRONG in src/client.rs
                    // Ours from before, until the PC notices that the old connection is gone.
                    if (ev.reason == PrivacyScreen.IN_USE && returning) connectionLost(ev.reason)
                    else if (ev.reason == PrivacyScreen.IN_USE) finish("Someone else is connected to this PC with the privacy screen on. Try again later.")
                    else if (ev.reason != "Wrong Password") finish("The PC refused the connection: ${ev.reason}")
                    else if (returning) finish("The connection was lost for too long. Go back and connect with the password the PC shows now.")
                    else finish("The PC refused the connection: ${ev.reason}", wrongPassword = true)
                is RustDeskSession.Event.EndedByPc ->
                    // "Closed manually by the peer" in src/server/connection.rs
                    finish(if (ev.reason.startsWith("Closed manually")) "The session was ended at the PC." else "The PC ended the session: ${ev.reason}")
                is RustDeskSession.Event.Error -> connectionLost(ev.reason)
            }
        }
        voiceCall.end(if (closed) null else "The call ended, because the connection ended", tellPc = false)
        player.release()
    }

    private val myName = android.os.Build.MODEL ?: "Ultra Remote"
    private val sessionId = Random.nextLong()
    /** Kept in memory while the session runs, because the connection for files has to log in too. */
    @Volatile private var login: Credentials? = null

    private val fileCopier = RustDeskFiles(::openFileLink) {
        shelves.getOrPut(login?.partnerId.orEmpty()) { RustDeskFiles.Shelf() }
    }
    override val files: RemoteFiles = fileCopier

    private val pcCommandLine = RustDeskCommandLine { openLink(RustDeskSession::buildCommandLineLogin) }
    override val commandLine: CommandLine = pcCommandLine

    private fun openFileLink(): FileLink = openLink(RustDeskSession::buildFileLogin)

    private fun openLink(login: (String, ByteArray, String, String, Long) -> LoginRequest): FileLink {
        val c = checkNotNull(this.login) { "the session has ended" }
        val peer = openPeer(c.partnerId) { _, _, _ -> }
        return SecureFileLink.open(peer.transport, peer.peerSignPk, c.password.toByteArray(Charsets.UTF_8), newChannel()) { hashed ->
            login(c.partnerId, hashed, MY_ID, myName, sessionId)
        }.also { peer.transport.setReadTimeout(Comeback.SILENCE_MS) } // the PC says something every second
    }

    override fun sendInput(event: InputEvent) {
        if (_status.value.state == SessionState.CONNECTED) input.trySend(event)
    }

    override suspend fun disconnect() {
        closed = true
        recorder.stop()
        files.close()
        pcCommandLine.finish()
        login = null
        io.cancel()
        video.release()
        sound?.release()
        runCatching { transport?.close() }
        voiceCall.end(tellPc = false)
        transport = null
        session = null
        _status.value = SessionStatus(SessionState.DISCONNECTED)
    }

    companion object {
        /** Interrupted copies by PC, kept while the app runs. */
        private val shelves = ConcurrentHashMap<String, RustDeskFiles.Shelf>()
        private const val TAG = "UltraRemoteSession"
        private const val RESTART_MS = 180_000L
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
