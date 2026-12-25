package net.ultraremote.app

import android.content.Intent
import android.content.res.Configuration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.input.PhysicalKeyHost
import net.ultraremote.app.shortcut.PcShortcuts
import net.ultraremote.app.ui.theme.UltraRemoteTheme
import net.ultraremote.app.update.AppUpdater

class MainActivity : ComponentActivity(), PhysicalKeyHost {
    override var onPhysicalKey: ((KeyEvent) -> Boolean)? = null

    @Suppress("RestrictedApi") // the lint rule is about ComponentActivity's own override
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = onPhysicalKey?.invoke(event) == true || super.dispatchKeyEvent(event)

    /** The PC whose home screen icon was tapped, until a screen has dealt with it. */
    private val tapped = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Load persisted server settings into the live config before any connection.
        SettingsStore(this).let {
            ConnectionManager.rendezvousHost = it.serverHost
            ConnectionManager.serverKey = it.serverKey
            ConnectionManager.web = it.web
        }
        // The application context, because this outlives the activity.
        val network = applicationContext.getSystemService(ConnectivityManager::class.java)
        ConnectionManager.onMeteredNetwork = { network.isActiveNetworkMetered }
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys set the PC's sound
        enableEdgeToEdge()
        if (savedInstanceState == null) tapped.value = PcShortcuts.tapped(intent)
        setContent {
            UltraRemoteTheme {
                UltraRemoteApp(tapped.collectAsStateWithLifecycle().value, onTappedDone = { tapped.value = null })
            }
        }
    }

    override fun onStart() {
        super.onStart()
        AppUpdater.checkNowAndThen(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        PcShortcuts.tapped(intent)?.let { tapped.value = it }
    }

    /** Switching between light and dark doesn't restart the app, so the bar symbols are recoloured here. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }
}
