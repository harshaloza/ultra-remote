package net.ultraremote.app.data

import android.content.Context
import net.ultraremote.app.input.PointerFeel
import net.ultraremote.app.transport.WebAddress

/**
 * Persists the rendezvous server host and key so they survive app restarts.
 * (Previously these lived only in a process-lifetime singleton and were lost on every relaunch.)
 */
class SettingsStore(context: Context) {

    private val prefs = context.getSharedPreferences("ultra_settings", Context.MODE_PRIVATE)

    var serverHost: String
        // Up to 0.5.2 a public server was filled in; that one is no longer used.
        get() = prefs.getString(KEY_HOST, "").orEmpty().takeUnless { it.endsWith(".rustdesk.com") }.orEmpty()
        set(value) = prefs.edit().putString(KEY_HOST, value).apply()

    var serverKey: String
        get() = prefs.getString(KEY_KEY, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KEY, value).apply()

    /** In a file of its own, which is kept out of backups (data_extraction_rules.xml), because of its secret. */
    private val webPrefs = context.getSharedPreferences("web_address", Context.MODE_PRIVATE)
    var web: WebAddress?
        get() = WebAddress.of(webPrefs.getString(KEY_WEB, "").orEmpty(), webPrefs.getString(KEY_WEB_SECRET, "").orEmpty())
        set(value) = webPrefs.edit().run { if (value == null) clear() else putString(KEY_WEB, value.address).putString(KEY_WEB_SECRET, value.secret) }.apply()

    /** Play the PC's sound, except on mobile data, where it starts off every time. */
    var sound: Boolean
        get() = prefs.getBoolean(KEY_SOUND, true)
        set(value) = prefs.edit().putBoolean(KEY_SOUND, value).apply()

    var shareClipboard: Boolean
        get() = prefs.getBoolean(KEY_CLIPBOARD, true)
        set(value) = prefs.edit().putBoolean(KEY_CLIPBOARD, value).apply()

    /** Glow around the PC's screen during a session. */
    var screenBorder: Boolean
        get() = prefs.getBoolean(KEY_BORDER, true)
        set(value) = prefs.edit().putBoolean(KEY_BORDER, value).apply()

    /** The PC's own pointer becomes our arrow during a session. Without it, only the phone shows an arrow of ours. */
    var arrowOnPc: Boolean
        get() = prefs.getBoolean(KEY_ARROW_ON_PC, true)
        set(value) = prefs.edit().putBoolean(KEY_ARROW_ON_PC, value).apply()

    /** Ask our GitHub page now and then whether there is a newer version of this app. */
    var lookForUpdates: Boolean
        get() = prefs.getBoolean(KEY_UPDATES, true)
        set(value) = prefs.edit().putBoolean(KEY_UPDATES, value).apply()

    var updateCheckedAt: Long
        get() = prefs.getLong(KEY_UPDATE_CHECKED, 0)
        set(value) = prefs.edit().putLong(KEY_UPDATE_CHECKED, value).apply()

    /** One floating button during a session, instead of the bar. */
    var floatingButton: Boolean
        get() = prefs.getBoolean(KEY_FLOATING, true)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING, value).apply()

    /** Where the user left it: at which side, and how far down from 0 to 1. */
    var floatingRight: Boolean
        get() = prefs.getBoolean(KEY_FLOATING_RIGHT, true)
        set(value) = prefs.edit().putBoolean(KEY_FLOATING_RIGHT, value).apply()
    var floatingDown: Float
        get() = prefs.getFloat(KEY_FLOATING_DOWN, 0.6f)
        set(value) = prefs.edit().putFloat(KEY_FLOATING_DOWN, value).apply()

    var pointerFeel: PointerFeel
        get() = PointerFeel(prefs.getInt(KEY_ARROW, PointerFeel.NORMAL), prefs.getInt(KEY_SCROLL, PointerFeel.NORMAL), prefs.getBoolean(KEY_REVERSED, false))
        set(value) = prefs.edit().putInt(KEY_ARROW, value.arrow).putInt(KEY_SCROLL, value.scroll).putBoolean(KEY_REVERSED, value.reversed).apply()

    /** Whether the user has been asked to allow the "session running" notification. */
    var askedToNotify: Boolean
        get() = prefs.getBoolean(KEY_ASKED_NOTIFY, false)
        set(value) = prefs.edit().putBoolean(KEY_ASKED_NOTIFY, value).apply()

    private companion object {
        const val KEY_BORDER = "screen_border"
        const val KEY_ARROW_ON_PC = "arrow_on_pc"
        const val KEY_UPDATES = "look_for_updates"
        const val KEY_UPDATE_CHECKED = "update_checked_at"
        const val KEY_ARROW = "arrow_speed"
        const val KEY_SCROLL = "scroll_speed"
        const val KEY_REVERSED = "scroll_reversed"
        const val KEY_FLOATING = "floating_button"
        const val KEY_FLOATING_RIGHT = "floating_right"
        const val KEY_FLOATING_DOWN = "floating_down"
        const val KEY_ASKED_NOTIFY = "asked_to_notify"
        const val KEY_SOUND = "sound"
        const val KEY_CLIPBOARD = "share_clipboard"
        const val KEY_HOST = "server_host"
        const val KEY_KEY = "server_key"
        const val KEY_WEB = "address"
        const val KEY_WEB_SECRET = "secret"
    }
}
