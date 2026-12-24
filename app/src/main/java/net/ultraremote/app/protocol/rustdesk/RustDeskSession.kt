package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import net.ultraremote.app.clipboard.ClipboardCodec
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.RemoteDisplay
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.proto.AudioFormat
import net.ultraremote.app.proto.AudioFrame
import net.ultraremote.app.proto.Auth2FA
import net.ultraremote.app.proto.ChatMessage
import net.ultraremote.app.proto.Clipboard
import net.ultraremote.app.proto.DisplayResolution
import net.ultraremote.app.proto.FileTransfer
import net.ultraremote.app.proto.ImageQuality
import net.ultraremote.app.proto.LoginRequest
import net.ultraremote.app.proto.LoginResponse
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.Misc
import net.ultraremote.app.proto.OptionMessage
import net.ultraremote.app.proto.PeerInfo
import net.ultraremote.app.proto.PermissionInfo
import net.ultraremote.app.proto.Resolution
import net.ultraremote.app.proto.SupportedDecoding
import net.ultraremote.app.proto.SupportedResolutions
import net.ultraremote.app.proto.SwitchDisplay
import net.ultraremote.app.proto.Terminal
import net.ultraremote.app.proto.TogglePrivacyMode
import net.ultraremote.app.proto.VideoFrame
import net.ultraremote.app.proto.VoiceCallRequest
import net.ultraremote.app.transport.Transport
import kotlin.random.Random

/**
 * Drives one established peer connection through RustDesk's secure handshake and login, then reads
 * the (decrypted) message stream. The caller supplies an already-connected [Transport] (direct P2P
 * or relay) and the peer's Ed25519 public key from the rendezvous response.
 *
 * Handshake order (controller side):
 *   ← Message{signed_id}                     (plaintext)
 *   → Message{public_key}                    (plaintext; establishes the secretbox channel)
 *   ← Message{hash}                          (encrypted: salt + challenge)
 *   → Message{login_request}                 (encrypted: hashed password)
 *   ← Message{login_response{peer_info|error}}
 *   → Message{auth_2fa}                      (only if the error was "2FA Required"; answered by another login_response)
 *   ← Message{video_frame ...}               (Phase 2b: decode onto the surface)
 */
class RustDeskSession(
    private val transport: Transport,
    private val peerSignPk: ByteArray,
    private val peerId: String,
    private val myId: String,
    private val myName: String,
    /** True on mobile data: ask for a lighter picture and adapt the frame rate to the link. */
    private val slowNetwork: Boolean = false,
    private val options: SessionOptions = SessionOptions(),
    /** Ties the connection for files to this session, so that the host accepts the password again. */
    private val sessionId: Long = Random.nextLong(),
    private val channel: SecureChannel = RustDeskSecureChannel(),
) {
    sealed interface Event {
        data class Secured(val note: String) : Event
        /** The PC wants a two-factor code: give it to [sendCode]. */
        data class CodeNeeded(val problem: String?) : Event
        data class LoggedIn(val width: Int, val height: Int, val host: String, val signInScreenReachable: Boolean,
            val privacySupported: Boolean = false, val commandLineSupported: Boolean = false,
            val borderSupported: Boolean = false, val borderAllowed: Boolean = false) : Event
        data class Displays(val all: List<RemoteDisplay>) : Event
        /** The host now shows another screen, or the shown one changed size. */
        data class DisplayShown(
            val index: Int, val width: Int, val height: Int,
            val sizes: List<ScreenSize> = emptyList(), val normal: ScreenSize? = null,
        ) : Event
        data class AdminWindowInFront(val inFront: Boolean) : Event
        data class AdminQuestionOpen(val open: Boolean) : Event
        data class FilesAllowed(val allowed: Boolean) : Event
        data class RestartAllowed(val allowed: Boolean) : Event
        data class RecordingAllowed(val allowed: Boolean) : Event
        data class PrivacyAllowed(val allowed: Boolean) : Event
        data class CallAnswered(val accepted: Boolean, val askedAt: Long) : Event
        data object CallEndedByPc : Event
        data class Privacy(val news: PrivacyScreen.News) : Event
        /** Where the shown display sits on the host's whole desktop. */
        data class DisplayOrigin(val x: Int, val y: Int) : Event
        /** Pointer place on the host's whole desktop. */
        data class Pointer(val x: Int, val y: Int) : Event
        data class ControlAllowed(val allowed: Boolean) : Event
        data class SoundAllowed(val allowed: Boolean) : Event
        data class SoundFormat(val sampleRate: Int, val channels: Int) : Event
        /** Not data classes, so that logging an event can't print what it carries. */
        class Sound(val packet: ByteArray) : Event
        class Copied(val what: net.ultraremote.app.clipboard.Copied) : Event
        class Said(val text: String) : Event
        data class VideoFrame(val data: ByteArray, val key: Boolean, val ptsMs: Long, val codec: Codec) : Event
        data class Rejected(val reason: String) : Event
        /** The PC, or someone at it, ended the session. */
        data class EndedByPc(val reason: String) : Event
        /** The connection broke. */
        data class Error(val reason: String) : Event
    }

    enum class Codec { VP9, VP8, H264, H265, AV1, UNSUPPORTED }

    /** Blocking run loop. Emits [Event]s until the connection ends. Call on an IO dispatcher. */
    fun run(password: ByteArray, onEvent: (Event) -> Unit) {
        try {
            openSecurely(transport, peerSignPk, channel)
            onEvent(Event.Secured("secretbox channel established"))

            while (true) {
                val body = transport.receiveFrame() ?: run {
                    onEvent(Event.Error(if (askedForCode) CODE_TOO_LATE else "Connection closed")); return
                }
                // A message we can't parse (e.g. a newer type) is skipped, not treated as a disconnect.
                val msg = runCatching { Message.parseFrom(channel.decrypt(body)) }
                    .getOrElse { if (it is InvalidProtocolBufferException) null else throw it } ?: continue
                when (msg.unionCase) {
                    Message.UnionCase.HASH -> {
                        val hashed = RustDeskAuth.hashPassword(password, msg.hash.salt, msg.hash.challenge)
                        sendLogin(hashed)
                    }
                    Message.UnionCase.LOGIN_RESPONSE ->
                        // On rejection stop here, so the reason isn't replaced by "Connection closed".
                        if (!handleLoginResponse(msg.loginResponse, onEvent)) return
                    Message.UnionCase.VIDEO_FRAME -> emitVideo(msg, onEvent)
                    // After login: a screen was plugged in or unplugged.
                    Message.UnionCase.PEER_INFO -> onEvent(Event.Displays(displaysOf(msg.peerInfo)))
                    Message.UnionCase.TEST_DELAY -> {
                        // The host's latency probe / keep-alive: echo it back unchanged.
                        if (!msg.testDelay.fromClient) {
                            send(msg)
                            adaptFrameRate(msg.testDelay.lastDelay)
                        }
                    }
                    Message.UnionCase.AUDIO_FRAME -> onEvent(Event.Sound(msg.audioFrame.data.toByteArray()))
                    Message.UnionCase.VOICE_CALL_RESPONSE ->
                        onEvent(Event.CallAnswered(msg.voiceCallResponse.accepted, msg.voiceCallResponse.reqTimestamp))
                    // The PC can't call us; it uses this only to hang up.
                    Message.UnionCase.VOICE_CALL_REQUEST -> if (!msg.voiceCallRequest.isConnect) onEvent(Event.CallEndedByPc)
                    Message.UnionCase.CLIPBOARD -> emitCopied(listOf(msg.clipboard), onEvent)
                    Message.UnionCase.MULTI_CLIPBOARDS -> emitCopied(msg.multiClipboards.clipboardsList, onEvent)
                    Message.UnionCase.CURSOR_POSITION ->
                        onEvent(Event.Pointer(msg.cursorPosition.x, msg.cursorPosition.y))
                    Message.UnionCase.MISC -> when (msg.misc.unionCase) {
                        Misc.UnionCase.SWITCH_DISPLAY -> msg.misc.switchDisplay.let {
                            onEvent(Event.DisplayOrigin(it.x, it.y))
                            onEvent(Event.DisplayShown(it.display, it.width, it.height, sizesOf(it.resolutions), sizeOf(it.originalResolution)))
                        }
                        // Sent only when RustDesk on the PC lacks the rights to click there.
                        Misc.UnionCase.FOREGROUND_WINDOW_ELEVATED ->
                            onEvent(Event.AdminWindowInFront(msg.misc.foregroundWindowElevated))
                        Misc.UnionCase.BACK_NOTIFICATION -> msg.misc.backNotification.let { n ->
                            if (n.hasPrivacyModeState()) PrivacyScreen.news(n.privacyModeState, n.details)?.let { onEvent(Event.Privacy(it)) }
                        }
                        Misc.UnionCase.UAC -> onEvent(Event.AdminQuestionOpen(msg.misc.uac))
                        Misc.UnionCase.PERMISSION_INFO -> {
                            val p = msg.misc.permissionInfo
                            when (p.permission) {
                                PermissionInfo.Permission.Keyboard -> onEvent(Event.ControlAllowed(p.enabled))
                                PermissionInfo.Permission.Audio -> onEvent(Event.SoundAllowed(p.enabled))
                                PermissionInfo.Permission.File -> onEvent(Event.FilesAllowed(p.enabled))
                                PermissionInfo.Permission.Restart -> onEvent(Event.RestartAllowed(p.enabled))
                                PermissionInfo.Permission.Recording -> onEvent(Event.RecordingAllowed(p.enabled))
                                PermissionInfo.Permission.PrivacyMode -> onEvent(Event.PrivacyAllowed(p.enabled))
                                PermissionInfo.Permission.Clipboard -> clipboardAllowed = p.enabled
                                else -> {}
                            }
                        }
                        Misc.UnionCase.CLOSE_REASON -> {
                            onEvent(Event.EndedByPc(msg.misc.closeReason))
                            return
                        }
                        Misc.UnionCase.CHAT_MESSAGE -> onEvent(Event.Said(msg.misc.chatMessage.text))
                        Misc.UnionCase.AUDIO_FORMAT ->
                            onEvent(Event.SoundFormat(msg.misc.audioFormat.sampleRate, msg.misc.audioFormat.channels))
                        else -> {}
                    }
                    else -> { /* ignore unhandled message types for now */ }
                }
            }
        } catch (e: Exception) {
            onEvent(Event.Error(e.message ?: e.toString()))
        } finally {
            runCatching { transport.close() }
        }
    }

    private fun sendLogin(hashedPassword: ByteArray) {
        val login = buildLoginRequest(peerId, hashedPassword, myId, myName, sessionId, slowNetwork, options)
        send(Message.newBuilder().setLoginRequest(login).build())
    }

    @Volatile private var askedForCode = false

    /** A dead connection is reported by the read loop, not here. */
    fun sendCode(code: String) {
        if (askedForCode) runCatching { send(Message.newBuilder().setAuth2Fa(Auth2FA.newBuilder().setCode(code)).build()) }
    }

    private val sendLock = Any()

    /** Encrypting and writing must be one step: the nonce is a counter, so order on the wire matters. */
    private fun send(msg: Message) = synchronized(sendLock) {
        transport.sendFrame(channel.encrypt(msg.toByteArray()))
    }

    @Volatile private var loggedIn = false

    private val governor = if (slowNetwork) FrameRateGovernor() else null
    private var framesSinceReport = 0

    private fun adaptFrameRate(delayMs: Int) {
        val frames = framesSinceReport
        framesSinceReport = 0
        val g = governor ?: return
        if (!loggedIn) return
        val fps = g.onReport(delayMs, frames)
        android.util.Log.d("UltraRemoteRate", "delay=$delayMs ms frames=$frames limit=${g.fps}${if (fps != null) " (changed)" else ""}")
        if (fps != null && !away) sendFrameRate(fps)
    }

    @Volatile private var away = false

    /** While the picture isn't on screen, ask for next to none of it; the connection and sound go on. */
    fun setAway(value: Boolean) {
        if (away == value) return
        away = value
        if (loggedIn) runCatching { sendFrameRate(if (value) AWAY_FPS else governor?.fps ?: NORMAL_FPS) }
    }

    private fun sendFrameRate(fps: Int) = send(misc { setOption(OptionMessage.newBuilder().setCustomFps(fps)) })

    fun showDisplay(index: Int) {
        // No width or height: with them the host would also change that screen's resolution.
        if (loggedIn) runCatching { send(misc { setSwitchDisplay(SwitchDisplay.newBuilder().setDisplay(index)) }) }
    }

    fun setScreenSize(index: Int, size: ScreenSize) {
        val wire = Resolution.newBuilder().setWidth(size.width).setHeight(size.height)
        if (loggedIn) runCatching {
            send(misc { setChangeDisplayResolution(DisplayResolution.newBuilder().setDisplay(index).setResolution(wire)) })
        }
    }

    fun setQuality(quality: PictureQuality) {
        val wire = when (quality) {
            PictureQuality.SHARP -> ImageQuality.Best
            PictureQuality.BALANCED -> ImageQuality.Balanced
            PictureQuality.FAST -> ImageQuality.Low
        }
        if (loggedIn) runCatching { send(misc { setOption(OptionMessage.newBuilder().setImageQuality(wire)) }) }
    }

    fun setBorder(on: Boolean) {
        if (loggedIn) runCatching { send(misc { setOption(OptionMessage.newBuilder().setScreenBorder(bool(on))) }) }
    }

    /**
     * Our arrow as the PC's pointer, or no pointer there at all. Only for our own Windows program: others would
     * also show their arrow in the picture we get.
     */
    fun setArrowOnPc(on: Boolean) {
        if (ourProgram) runCatching { send(misc { setOption(OptionMessage.newBuilder().setShowMyCursor(bool(on)).setHidePointer(bool(!on))) }) }
    }

    @Volatile private var ourProgram = false
    @Volatile private var privacyKey: String? = null

    fun setPrivacy(on: Boolean) {
        val key = privacyKey ?: return
        if (loggedIn) runCatching { send(misc { setTogglePrivacyMode(TogglePrivacyMode.newBuilder().setImplKey(key).setOn(on)) }) }
    }

    private fun callRequest(connect: Boolean, at: Long) =
        Message.newBuilder().setVoiceCallRequest(VoiceCallRequest.newBuilder().setIsConnect(connect).setReqTimestamp(at)).build()

    /** Rings at the PC. @param at comes back in [Event.CallAnswered]. @return false when it can't have reached the PC. */
    fun askForCall(at: Long): Boolean = loggedIn && runCatching { send(callRequest(true, at)) }.isSuccess

    fun endCall() {
        runCatching { send(callRequest(false, System.currentTimeMillis())) }
    }

    /** Must come before the first [sendVoice]. */
    fun startVoice(sampleRate: Int, channels: Int) {
        runCatching { send(misc { setAudioFormat(AudioFormat.newBuilder().setSampleRate(sampleRate).setChannels(channels)) }) }
    }

    fun sendVoice(packet: ByteArray) {
        runCatching { send(Message.newBuilder().setAudioFrame(AudioFrame.newBuilder().setData(ByteString.copyFrom(packet))).build()) }
    }

    /** Restarts Windows at once, without waiting for open programs. */
    fun restartPc() {
        if (loggedIn) runCatching { send(misc { setRestartRemoteDevice(true) }) }
    }

    /** Ask the host for a full keyframe. Does nothing before login, when a keyframe comes anyway. */
    fun refreshVideo() {
        if (loggedIn) runCatching { send(misc { setRefreshVideo(true) }) }
    }

    /**
     * Tells the PC a recording is running. It then starts the video again from a whole picture, and
     * sends another every few seconds, without which one couldn't jump to a place in the recording.
     */
    fun setRecording(on: Boolean) {
        if (loggedIn) runCatching { send(misc { setClientRecordStatus(on) }) }
    }

    /** @return false when it can't have reached the PC. The PC never confirms one that did. */
    fun say(text: String): Boolean =
        loggedIn && runCatching { send(misc { setChatMessage(ChatMessage.newBuilder().setText(text)) }) }.isSuccess

    /** Send mouse or keyboard input. A dead connection is reported by the read loop, not here. */
    fun sendInput(msg: Message) {
        if (loggedIn) runCatching { send(msg) }
    }

    @Volatile private var clipboardAllowed = true

    /** Give the PC what was copied on the phone, unless either side has sharing switched off. @return false when it can't have reached the PC. */
    fun sendCopied(copied: net.ultraremote.app.clipboard.Copied): Boolean =
        loggedIn && options.shareClipboard && clipboardAllowed && runCatching { send(ClipboardCodec.message(copied)) }.isSuccess

    private fun emitCopied(items: List<Clipboard>, onEvent: (Event) -> Unit) {
        if (options.shareClipboard) ClipboardCodec.read(items)?.let { onEvent(Event.Copied(it)) }
    }

    /** While off, the host sends no sound at all, so it costs no data. */
    fun setSound(on: Boolean) {
        if (loggedIn) runCatching { send(misc { setOption(OptionMessage.newBuilder().setDisableAudio(bool(!on))) }) }
    }

    /** @return false when the host rejected the login, so that nothing more will come. */
    private fun handleLoginResponse(resp: LoginResponse, onEvent: (Event) -> Unit): Boolean {
        when (val answer = LoginAnswer.of(resp, askedForCode)) {
            is LoginAnswer.Refused -> {
                onEvent(Event.Rejected(answer.reason))
                return false
            }
            is LoginAnswer.CodeNeeded -> {
                askedForCode = true
                onEvent(Event.CodeNeeded(answer.problem))
            }
            is LoginAnswer.Accepted -> {
                askedForCode = false
                loggedIn = true
                privacyKey = PrivacyScreen.keyFor(answer.pc)
                val displays = answer.pc.displaysList
                val d = displays.getOrNull(answer.pc.currentDisplay) ?: displays.firstOrNull()
                onEvent(Event.DisplayOrigin(d?.x ?: 0, d?.y ?: 0))
                onEvent(
                    Event.LoggedIn(
                        width = d?.width ?: 0,
                        height = d?.height ?: 0,
                        host = answer.pc.hostname,
                        signInScreenReachable = answer.pc.sasEnabled,
                        privacySupported = privacyKey != null,
                        commandLineSupported = answer.pc.features.terminal,
                        borderSupported = BORDER in answer.pc.platformAdditions,
                        borderAllowed = "$BORDER:true" in answer.pc.platformAdditions,
                    )
                )
                ourProgram = BORDER in answer.pc.platformAdditions
                setArrowOnPc(options.arrowOnPc)
                onEvent(Event.Displays(displaysOf(answer.pc)))
                if (d != null) onEvent(
                    Event.DisplayShown(displays.indexOf(d), d.width, d.height, sizesOf(answer.pc.resolutions), sizeOf(d.originalResolution))
                )
            }
        }
        return true
    }

    private fun emitVideo(msg: Message, onEvent: (Event) -> Unit) {
        val vf = msg.videoFrame
        val (frames, codec) = when (vf.unionCase) {
            VideoFrame.UnionCase.VP9S -> vf.vp9S.framesList to Codec.VP9
            VideoFrame.UnionCase.VP8S -> vf.vp8S.framesList to Codec.VP8
            VideoFrame.UnionCase.H264S -> vf.h264S.framesList to Codec.H264
            VideoFrame.UnionCase.H265S -> vf.h265S.framesList to Codec.H265
            VideoFrame.UnionCase.AV1S -> vf.av1S.framesList to Codec.AV1
            else -> emptyList<net.ultraremote.app.proto.EncodedVideoFrame>() to Codec.UNSUPPORTED
        }
        framesSinceReport += frames.size
        for (f in frames) {
            onEvent(Event.VideoFrame(f.data.toByteArray(), f.key, f.pts, codec))
        }
    }

    companion object {
        /** We only decode VP9, so tell the host not to send anything else. */
        private val LOGIN_OPTIONS: OptionMessage = OptionMessage.newBuilder()
            .setShowRemoteCursor(OptionMessage.BoolOption.Yes)
            .setSupportedDecoding(
                SupportedDecoding.newBuilder().setAbilityVp9(1).setPrefer(SupportedDecoding.PreferCodec.VP9)
            )
            .build()

        /** Mobile data: a lighter picture, and a frame rate limit that [FrameRateGovernor] then moves. */
        private val SLOW_NETWORK_OPTIONS: OptionMessage = LOGIN_OPTIONS.toBuilder()
            .setImageQuality(ImageQuality.Low)
            .setCustomFps(FrameRateGovernor.START_FPS)
            .build()

        private const val CODE_TOO_LATE =
            "The connection closed before a code was accepted. The PC waits about 3 minutes for it. Connect again to try once more."

        /** In the PC's description when it is our own program, with whether its settings allow the border. */
        private const val BORDER = "\"screen_border\""

        private const val AWAY_FPS = 1
        /** What the host uses when it isn't told anything. */
        private const val NORMAL_FPS = 30

        private fun bool(b: Boolean) = if (b) OptionMessage.BoolOption.Yes else OptionMessage.BoolOption.No

        fun displaysOf(info: PeerInfo): List<RemoteDisplay> = info.displaysList.map { RemoteDisplay(it.width, it.height) }

        private fun sizesOf(r: SupportedResolutions) = r.resolutionsList.mapNotNull(::sizeOf)

        /** Null when the PC left it out. */
        private fun sizeOf(r: Resolution) = if (r.width > 0 && r.height > 0) ScreenSize(r.width, r.height) else null

        fun misc(build: Misc.Builder.() -> Unit): Message =
            Message.newBuilder().setMisc(Misc.newBuilder().apply(build)).build()

        /**
         * `username` is the HOST's id, not ours: the host answers "Offline" when it differs from its
         * own (rustdesk src/server/connection.rs; client side: create_login_msg `username: pure_id`).
         */
        fun buildLoginRequest(
            peerId: String,
            hashedPassword: ByteArray,
            myId: String,
            myName: String,
            sessionId: Long,
            slowNetwork: Boolean = false,
            options: SessionOptions = SessionOptions(),
        ): LoginRequest = login(peerId, hashedPassword, myId, myName, sessionId)
            // No video_ack_required: waiting a round trip per frame makes distant relays crawl. The host
            // paces itself from the TEST_DELAY echoes instead, as it does for the official client.
            .setOption(
                (if (slowNetwork) SLOW_NETWORK_OPTIONS else LOGIN_OPTIONS).toBuilder()
                    .setDisableAudio(bool(!options.sound))
                    .setDisableClipboard(bool(!options.shareClipboard))
                    .setScreenBorder(bool(options.border))
            )
            .build()

        /** For a second connection that only carries files. */
        fun buildFileLogin(peerId: String, hashedPassword: ByteArray, myId: String, myName: String, sessionId: Long): LoginRequest =
            login(peerId, hashedPassword, myId, myName, sessionId)
                .setFileTransfer(FileTransfer.getDefaultInstance()) // starts in the user's own folder
                .build()

        /** For a second connection that only carries a command line, run by the user signed in to Windows. */
        fun buildCommandLineLogin(peerId: String, hashedPassword: ByteArray, myId: String, myName: String, sessionId: Long): LoginRequest =
            login(peerId, hashedPassword, myId, myName, sessionId)
                .setTerminal(Terminal.getDefaultInstance())
                .build()

        private fun login(peerId: String, hashedPassword: ByteArray, myId: String, myName: String, sessionId: Long) =
            LoginRequest.newBuilder()
                .setUsername(peerId)
                .setPassword(ByteString.copyFrom(hashedPassword))
                .setMyId(myId)
                .setMyName(myName)
                .setMyPlatform("Android")
                .setSessionId(sessionId)
                .setVersion(RendezvousClient.CLIENT_VERSION)
    }
}
