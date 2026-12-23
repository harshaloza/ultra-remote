package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import net.ultraremote.app.proto.ImageQuality
import net.ultraremote.app.proto.LoginRequest
import net.ultraremote.app.proto.LoginResponse
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.Misc
import net.ultraremote.app.proto.OptionMessage
import net.ultraremote.app.proto.PermissionInfo
import net.ultraremote.app.proto.PublicKey
import net.ultraremote.app.proto.SupportedDecoding
import net.ultraremote.app.proto.VideoFrame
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
    private val channel: RustDeskSecureChannel = RustDeskSecureChannel(),
) {
    sealed interface Event {
        data class Secured(val note: String) : Event
        data class LoggedIn(val width: Int, val height: Int, val host: String) : Event
        /** Where the shown display sits on the host's whole desktop. */
        data class DisplayOrigin(val x: Int, val y: Int) : Event
        /** Pointer place on the host's whole desktop. */
        data class Pointer(val x: Int, val y: Int) : Event
        data class ControlAllowed(val allowed: Boolean) : Event
        data class VideoFrame(val data: ByteArray, val key: Boolean, val ptsMs: Long, val codec: Codec) : Event
        data class Rejected(val reason: String) : Event
        data class Error(val reason: String) : Event
    }

    enum class Codec { VP9, VP8, H264, H265, AV1, UNSUPPORTED }

    /** Blocking run loop. Emits [Event]s until the connection ends. Call on an IO dispatcher. */
    fun run(password: ByteArray, onEvent: (Event) -> Unit) {
        try {
            // 1. Expect signed_id (plaintext).
            val first = firstMessage() ?: run {
                onEvent(Event.Error("Peer closed before handshake")); return
            }
            if (first.unionCase != Message.UnionCase.SIGNED_ID) {
                onEvent(Event.Error("Expected signed_id, got ${first.unionCase}")); return
            }

            // 2. Establish the secretbox channel and send our public_key (plaintext).
            val mat = channel.establishAsInitiator(first.signedId.id.toByteArray(), peerSignPk)
            val pk = Message.newBuilder()
                .setPublicKey(
                    PublicKey.newBuilder()
                        .setAsymmetricValue(ByteString.copyFrom(mat.asymmetricValue))
                        .setSymmetricValue(ByteString.copyFrom(mat.symmetricValue))
                        .setKxVersion(0)
                )
                .build()
            transport.sendFrame(pk.toByteArray())
            onEvent(Event.Secured("secretbox channel established"))

            // 3. Read the encrypted stream.
            while (true) {
                val body = transport.receiveFrame() ?: run {
                    onEvent(Event.Error("Connection closed")); return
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
                    Message.UnionCase.TEST_DELAY -> {
                        // The host's latency probe / keep-alive: echo it back unchanged.
                        if (!msg.testDelay.fromClient) {
                            send(msg)
                            adaptFrameRate(msg.testDelay.lastDelay)
                        }
                    }
                    Message.UnionCase.CURSOR_POSITION ->
                        onEvent(Event.Pointer(msg.cursorPosition.x, msg.cursorPosition.y))
                    Message.UnionCase.MISC -> when (msg.misc.unionCase) {
                        Misc.UnionCase.SWITCH_DISPLAY ->
                            onEvent(Event.DisplayOrigin(msg.misc.switchDisplay.x, msg.misc.switchDisplay.y))
                        Misc.UnionCase.PERMISSION_INFO -> {
                            val p = msg.misc.permissionInfo
                            if (p.permission == PermissionInfo.Permission.Keyboard) onEvent(Event.ControlAllowed(p.enabled))
                        }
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
        val login = buildLoginRequest(peerId, hashedPassword, myId, myName, Random.nextLong(), slowNetwork)
        send(Message.newBuilder().setLoginRequest(login).build())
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
        if (fps != null) send(misc { setOption(OptionMessage.newBuilder().setCustomFps(fps)) })
    }

    /** Ask the host for a full keyframe. Does nothing before login, when a keyframe comes anyway. */
    fun refreshVideo() {
        if (loggedIn) runCatching { send(misc { setRefreshVideo(true) }) }
    }

    /** Send mouse or keyboard input. A dead connection is reported by the read loop, not here. */
    fun sendInput(msg: Message) {
        if (loggedIn) runCatching { send(msg) }
    }

    /** @return true when logged in, false when the host rejected the login. */
    private fun handleLoginResponse(resp: LoginResponse, onEvent: (Event) -> Unit): Boolean {
        when (resp.unionCase) {
            LoginResponse.UnionCase.ERROR -> onEvent(Event.Rejected(resp.error))
            LoginResponse.UnionCase.PEER_INFO -> {
                loggedIn = true
                val displays = resp.peerInfo.displaysList
                val d = displays.getOrNull(resp.peerInfo.currentDisplay) ?: displays.firstOrNull()
                onEvent(Event.DisplayOrigin(d?.x ?: 0, d?.y ?: 0))
                onEvent(
                    Event.LoggedIn(
                        width = d?.width ?: 0,
                        height = d?.height ?: 0,
                        host = resp.peerInfo.hostname,
                    )
                )
            }
            else -> onEvent(Event.Rejected("Empty login response"))
        }
        return resp.unionCase == LoginResponse.UnionCase.PEER_INFO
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

    /** Reads the single plaintext [Message] that opens the handshake. */
    private fun firstMessage(): Message? {
        val body = transport.receiveFrame() ?: return null
        return runCatching { Message.parseFrom(body) }.getOrNull()
    }

    companion object {
        /** We only decode VP9 and don't play sound, so tell the host not to send anything else. */
        private val LOGIN_OPTIONS: OptionMessage = OptionMessage.newBuilder()
            .setDisableAudio(OptionMessage.BoolOption.Yes)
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
        ): LoginRequest = LoginRequest.newBuilder()
            .setUsername(peerId)
            .setPassword(ByteString.copyFrom(hashedPassword))
            .setMyId(myId)
            .setMyName(myName)
            .setMyPlatform("Android")
            .setSessionId(sessionId)
            .setVersion(RendezvousClient.CLIENT_VERSION)
            // No video_ack_required: waiting a round trip per frame makes distant relays crawl. The host
            // paces itself from the TEST_DELAY echoes instead, as it does for the official client.
            .setOption(if (slowNetwork) SLOW_NETWORK_OPTIONS else LOGIN_OPTIONS)
            .build()
    }
}
