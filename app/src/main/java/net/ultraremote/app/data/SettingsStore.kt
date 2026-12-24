package net.ultraremote.app.data

import android.content.Context
import net.ultraremote.app.protocol.rustdesk.RustDeskProtocolEngine

/**
 * Persists the rendezvous server host and key so they survive app restarts.
 * (Previously these lived only in a process-lifetime singleton and were lost on every relaunch.)
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("ultra_settings", Context.MODE_PRIVATE)

    var serverHost: String
        get() = prefs.getString(KEY_HOST, RustDeskProtocolEngine.DEFAULT_RENDEZVOUS) ?: RustDeskProtocolEngine.DEFAULT_RENDEZVOUS
        set(value) = prefs.edit().putString(KEY_HOST, value).apply()

    var serverKey: String
        get() = prefs.getString(KEY_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KEY, value).apply()

    /** Play the PC's sound, except on mobile data, where it starts off every time. */
    var sound: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUND, value).apply()

    var shareClipboard: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD, true)
        set(value) = prefs.edit().putBoolean(KEY_CLIPBOARD, value).apply()

    /** One floating button during a session, instead of the bar. */
    var floatingButton: Boolean
        get() = prefs.getBoolean(KEY_FLOATING, false)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING, value).apply()

    /** Where the user left it: at which side, and how far down from 0 to 1. */
    var floatingRight: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_RIGHT, true)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING_RIGHT, value).apply()
    var floatingDown: Float
        get() = prefs.getFloat(KEY_FLOATING_DOWN, 0.6f)
        set(value) = prefs.edit().putFloat(KEY_FLOATING_DOWN, value).apply()

    /** Whether the user has been asked to allow the "session running" notification. */
    var askedToNotify: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIFY, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED_NOTIFY, value).apply()

    private companion object {
        const val KEY_FLOATING = "floating_button"
        const val KEY_FLOATING_RIGHT = "floating_right"
        const val KEY_FLOATING_DOWN = "floating_down"
        const val KEY_ASKED_NOTIFY = "asked_to_notify"
        const val KEY_SOUND = "sound"
        const val KEY_CLIPBOARD = "share_clipboard"
        const val KEY_HOST = "server_host"
        const val KEY_KEY = "server_key"
    }
}
