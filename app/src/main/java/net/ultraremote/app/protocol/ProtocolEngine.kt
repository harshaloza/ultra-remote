package net.ultraremote.app.protocol

import android.graphics.Bitmap
import android.view.Surface
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import net.ultraremote.app.chat.ChatLine
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.record.RecordingEnd
import net.ultraremote.app.record.RecordingState
import net.ultraremote.app.terminal.CommandLine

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
    suspend fun connect(credentials: Credentials, options: SessionOptions = SessionOptions())

    /** Give the PC its two-factor code, while the state is CODE_NEEDED. */
    fun sendCode(code: String)

    /** Called when the pointer is moved at the PC, in pixels of the shown screen. */
    fun setPointerListener(listener: (x: Int, y: Int) -> Unit)

    /** Queue a mouse/keyboard event for the peer. Never blocks; order is kept. */
    fun sendInput(event: InputEvent)

    /** Text or a picture copied on the PC. Only the newest is kept when nobody is collecting. */
    val copiedOnPc: Flow<Copied>

    /** Put something copied on the phone on the PC's clipboard. @return false when it can't have reached the PC. */
    suspend fun sendCopied(copied: Copied): Boolean

    /** What was said in this session, oldest first. */
    val chat: StateFlow<List<ChatLine>>

    /** Send a message to the person at the PC. */
    fun say(text: String)

    val files: RemoteFiles

    val commandLine: CommandLine

    /** Switch the PC's sound on or off during the session. */
    fun setSound(on: Boolean)

    /** Show another of the PC's screens, by its place in [SessionStatus.displays]. */
    fun showDisplay(index: Int)

    /** Give the shown screen another size, one of [SessionStatus.sizes]. The PC undoes it when the session ends. */
    fun setScreenSize(size: ScreenSize)

    fun setQuality(quality: PictureQuality)

    /** Cover the PC's screens, or show them again. [SessionStatus.privacyOn] follows once the PC confirms it. */
    fun setPrivacy(on: Boolean)

    /** Every answer of the PC about that, in words for the user. */
    val privacyNews: Flow<String>

    /** Glow around the PC's screen while we are connected. [SessionStatus.borderOn] follows at once. */
    fun setBorder(on: Boolean)

    /** Our arrow as the PC's pointer, too. [SessionStatus.arrowOnPc] follows at once. */
    fun setArrowOnPc(on: Boolean)

    /** Ring at the PC. [SessionStatus.call] follows. The app must be allowed to use the microphone. */
    fun call()

    /** Also stops the ringing. */
    fun hangUp()

    /** Stay in the call without being heard. */
    fun setMicrophoneOff(off: Boolean)

    /** Why a call ended, unless the user hung up. */
    val callNews: Flow<String>

    /** Restart the PC at once; unsaved work there is lost. */
    fun restartPc()

    /** The picture on screen in its own size, or null when there is none. Called on any thread. */
    fun screenshot(onDone: (Bitmap?) -> Unit)

    val recording: StateFlow<RecordingState>

    /**
     * Records until [stopRecording], the end of the session, or a problem.
     *
     * @param newFile gives the next file, or null when there can't be another one. A new one is needed
     *   when the PC's screen changes size.
     * @param onEnd called on any thread once everything is saved.
     */
    fun startRecording(newFile: () -> SaveTarget?, onEnd: (RecordingEnd) -> Unit)

    fun stopRecording()

    /** Tell the engine the user switched to another app, or came back. */
    fun setAway(value: Boolean)

    /** Tear down the session and release transports/codecs. */
    suspend fun disconnect()
}
