package net.ultraremote.app.session

import android.graphics.Bitmap
import android.view.Surface
import kotlinx.coroutines.flow.StateFlow
import net.ultraremote.app.clipboard.Copied
import net.ultraremote.app.domain.model.Credentials
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.files.SaveTarget
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.KeyboardController
import net.ultraremote.app.input.MouseController
import net.ultraremote.app.input.PhysicalKeyboard
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.protocol.ProtocolEngine
import net.ultraremote.app.record.RecordingEnd

/**
 * Owns the lifetime of one remote session and exposes input controllers to the UI.
 * The UI holds a SessionManager, never a ProtocolEngine directly.
 */
class SessionManager(private val engine: ProtocolEngine) {

    val status: StateFlow<SessionStatus> = engine.status

    val mouse = MouseController { engine.sendInput(it) }
    val keyboard = KeyboardController { engine.sendInput(it) }
    /** A keyboard connected to the phone. */
    val physicalKeyboard = PhysicalKeyboard { engine.sendInput(it) }

    val files get() = engine.files
    val commandLine get() = engine.commandLine
    /** Types in the command line instead of on the PC's screen. */
    val commandKeyboard = KeyboardController { engine.commandLine.type(it) }
    val chat get() = engine.chat
    fun say(text: String) = engine.say(text)
    val copiedOnPc = engine.copiedOnPc
    suspend fun sendCopied(copied: Copied) = engine.sendCopied(copied)
    fun showDisplay(index: Int) = engine.showDisplay(index)
    fun setScreenSize(size: ScreenSize) = engine.setScreenSize(size)
    fun setQuality(quality: PictureQuality) = engine.setQuality(quality)
    fun setPrivacy(on: Boolean) = engine.setPrivacy(on)
    fun setBorder(on: Boolean) = engine.setBorder(on)
    fun setArrowOnPc(on: Boolean) = engine.setArrowOnPc(on)
    val privacyNews get() = engine.privacyNews
    fun call() = engine.call()
    fun hangUp() = engine.hangUp()
    fun setMicrophoneOff(off: Boolean) = engine.setMicrophoneOff(off)
    val callNews get() = engine.callNews
    fun restartPc() = engine.restartPc()
    fun lockPc() = engine.sendInput(InputEvent.Key(RemoteKey.LOCK_PC))
    fun ctrlAltDel() = engine.sendInput(InputEvent.Key(RemoteKey.CTRL_ALT_DEL))
    fun taskManager() = engine.sendInput(
        InputEvent.Key(RemoteKey.ESCAPE, setOf(InputEvent.Modifier.CTRL, InputEvent.Modifier.SHIFT))
    )
    fun screenshot(onDone: (Bitmap?) -> Unit) = engine.screenshot(onDone)
    val recording get() = engine.recording
    fun startRecording(newFile: () -> SaveTarget?, onEnd: (RecordingEnd) -> Unit) = engine.startRecording(newFile, onEnd)
    fun stopRecording() = engine.stopRecording()
    fun setAway(value: Boolean) = engine.setAway(value)
    fun setSound(on: Boolean) = engine.setSound(on)

    init {
        engine.setPointerListener(mouse::hostMoved)
        mouse.modifiers = { physicalKeyboard.modifiers }
    }

    fun setVideoSurface(surface: Surface?) = engine.setVideoSurface(surface)

    suspend fun connect(credentials: Credentials, options: SessionOptions) = engine.connect(credentials, options)

    fun sendCode(code: String) = engine.sendCode(code)

    suspend fun disconnect() = engine.disconnect()
}
