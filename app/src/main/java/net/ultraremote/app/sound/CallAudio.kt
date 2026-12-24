package net.ultraremote.app.sound

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/** Sets the phone up for a call: other apps go quiet, and the voice comes from a headset or the loudspeaker. */
class CallAudio(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var on = false
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        )
        .setOnAudioFocusChangeListener {}
        .build()

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = route()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = route()
    }

    /** Call on the UI thread. */
    fun set(inCall: Boolean) {
        if (inCall == on) return
        on = inCall
        if (inCall) {
            runCatching { audio.requestAudioFocus(focus) }
            runCatching { audio.mode = AudioManager.MODE_IN_COMMUNICATION }
            audio.registerAudioDeviceCallback(devices, Handler(Looper.getMainLooper())) // calls route() at once
        } else {
            audio.unregisterAudioDeviceCallback(devices)
            runCatching { if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else loudspeaker(false) }
            runCatching { audio.mode = AudioManager.MODE_NORMAL }
            runCatching { audio.abandonAudioFocusRequest(focus) }
        }
    }

    private fun route() {
        if (!on) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                val there = audio.availableCommunicationDevices
                val best = HEADSETS.firstNotNullOfOrNull { type -> there.firstOrNull { it.type == type } }
                    ?: there.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                if (best != null) audio.setCommunicationDevice(best)
            } else {
                loudspeaker(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).none { it.type in HEADSETS })
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun loudspeaker(on: Boolean) {
        audio.isSpeakerphoneOn = on
    }

    private companion object {
        /** Best first. The numbers of newer kinds are only compared, so older Androids don't mind. */
        val HEADSETS = listOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
