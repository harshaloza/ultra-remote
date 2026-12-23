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

    private companion object {
        const val KEY_HOST = "server_host"
        const val KEY_KEY = "server_key"
    }
}
