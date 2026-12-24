package net.ultraremote.app.protocol.rustdesk

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.sound.Microphone

/**
 * One call at a time with the person at the PC. The phone rings and someone there accepts; the PC then
 * sends its microphone in place of its own sound. The microphone here runs only between accepting and
 * hanging up. RustDesk has no calls in the other direction.
 *
 * Its functions send to the PC, so they must not be called on the UI thread.
 */
class VoiceCall(
    private val scope: CoroutineScope,
    private val newMicrophone: () -> Microphone,
    /** Called before anything that belongs to the new state is sent. */
    private val onState: (CallState) -> Unit,
    private val tell: (String) -> Unit,
    private val ringMs: Long = 45_000,
) {
    private var state = CallState.NONE
    private var line: RustDeskSession? = null
    private var askedAt = 0L
    private var ringing: Job? = null
    private var microphone: Microphone? = null

    @Synchronized
    fun call(session: RustDeskSession) {
        if (state != CallState.NONE) return
        askedAt = System.currentTimeMillis()
        if (!session.askForCall(askedAt)) return
        line = session
        to(CallState.RINGING)
        val mine = askedAt
        ringing = scope.launch {
            delay(ringMs)
            unanswered(mine)
        }
    }

    @Synchronized
    private fun unanswered(call: Long) {
        if (state == CallState.RINGING && askedAt == call) end("Nobody answered at the PC")
    }

    /** @param askedAt the PC repeats what [call] sent, so that a late answer can't start another call. */
    @Synchronized
    fun answered(accepted: Boolean, askedAt: Long) {
        val session = line ?: return
        if (state != CallState.RINGING || askedAt != this.askedAt) return
        ringing?.cancel()
        if (!accepted) return end("The call was declined at the PC", tellPc = false)
        to(CallState.TALKING)
        session.startVoice(Microphone.RATE, channels = 1)
        val mic = newMicrophone()
        microphone = mic
        mic.start(session::sendVoice) { scope.launch { failed(mic) } }
    }

    @Synchronized
    private fun failed(mic: Microphone) {
        if (microphone === mic) end("The call ended, because the phone's microphone can't be used now")
    }

    @Synchronized
    fun setMicrophoneOff(off: Boolean) {
        microphone?.off = off
    }

    /** @param why for the user, or null when they already know. */
    @Synchronized
    fun end(why: String? = null, tellPc: Boolean = true) {
        if (state == CallState.NONE) return
        ringing?.cancel()
        microphone?.stop()
        microphone = null
        if (tellPc) line?.endCall()
        line = null
        to(CallState.NONE)
        why?.let(tell)
    }

    private fun to(new: CallState) {
        state = new
        onState(new)
    }
}
