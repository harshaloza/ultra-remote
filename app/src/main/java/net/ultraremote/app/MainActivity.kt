package net.ultraremote.app

import android.content.res.Configuration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.ui.theme.UltraRemoteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Load persisted server settings into the live config before any connection.
        SettingsStore(this).let {
            ConnectionManager.rendezvousHost = it.serverHost
            ConnectionManager.serverKey = it.serverKey
        }
        // The application context, because this outlives the activity.
        val network = applicationContext.getSystemService(ConnectivityManager::class.java)
        ConnectionManager.onMeteredNetwork = { network.isActiveNetworkMetered }
        volumeControlStream = AudioManager.STREAM_MUSIC // the volume keys set the PC's sound
        enableEdgeToEdge()
        setContent {
            UltraRemoteTheme {
                UltraRemoteApp()
            }
        }
    }

    /** Switching between light and dark doesn't restart the app, so the bar symbols are recoloured here. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableEdgeToEdge()
    }
}
