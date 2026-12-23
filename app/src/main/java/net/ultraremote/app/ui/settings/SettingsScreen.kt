package net.ultraremote.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.protocol.rustdesk.RustDeskProtocolEngine
import androidx.compose.material3.TextButton

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var host by remember { mutableStateOf(ConnectionManager.rendezvousHost) }
    var key by remember { mutableStateOf(ConnectionManager.serverKey) }
    var share by remember { mutableStateOf(SettingsStore(context).shareClipboard) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
        ) {
            Text("Rendezvous / ID server", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Use RustDesk's public server, or point at your own self-hosted hbbs for full control.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text("Server host") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = key,
                onValueChange = { key = it.trim() },
                label = { Text("Key (leave blank for the public server)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = {
                    if (host.isNotBlank()) ConnectionManager.rendezvousHost = host
                    ConnectionManager.serverKey = key
                    SettingsStore(context).apply { serverHost = host; serverKey = key }
                    onBack()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
            TextButton(
                onClick = {
                    host = RustDeskProtocolEngine.DEFAULT_RENDEZVOUS
                    key = ""
                },
                enabled = host != RustDeskProtocolEngine.DEFAULT_RENDEZVOUS || key.isNotEmpty(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Fill in RustDesk's public server") }
            Spacer(Modifier.height(24.dp))
            Text("During a session", style = MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Share copied text")
                    Text(
                        "Text you copy on the phone can be pasted on the PC, and the other way round. Used from the next connection.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = share, onCheckedChange = { share = it; SettingsStore(context).shareClipboard = it })
            }
        }
    }
}
