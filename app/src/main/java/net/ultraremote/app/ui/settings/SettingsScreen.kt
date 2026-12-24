package net.ultraremote.app.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ultraremote.app.ui.theme.mainButton
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.protocol.rustdesk.RustDeskProtocolEngine
import net.ultraremote.app.ui.connect.UpdateCard
import net.ultraremote.app.ui.remote.PointerSettings
import net.ultraremote.app.update.AppUpdater
import net.ultraremote.app.update.UpdateState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val store = remember { SettingsStore(context) }
    var host by remember { mutableStateOf(ConnectionManager.rendezvousHost) }
    var key by remember { mutableStateOf(ConnectionManager.serverKey) }
    var share by remember { mutableStateOf(store.shareClipboard) }
    var sound by remember { mutableStateOf(store.sound) }
    var feel by remember { mutableStateOf(store.pointerFeel) }
    var border by remember { mutableStateOf(store.screenBorder) }
    var arrowOnPc by remember { mutableStateOf(store.arrowOnPc) }
    var lookForUpdates by remember { mutableStateOf(store.lookForUpdates) }
    val update by AppUpdater.state.collectAsStateWithLifecycle()
    var floating by remember { mutableStateOf(store.floatingButton) }
    val changed = host != ConnectionManager.rendezvousHost || key != ConnectionManager.serverKey
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }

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
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Section("During a session") {
                Toggle("Share what you copy", "Copy text or a picture on one device and paste it on the other.", share) {
                    share = it; store.shareClipboard = it
                }
                Spacer(Modifier.height(16.dp))
                Toggle("Play the PC's sound", "On mobile data it starts muted, to keep the picture smooth.", sound) {
                    sound = it; store.sound = it
                }
                Spacer(Modifier.height(16.dp))
                Toggle("Glowing border on the PC", "Shows on the PC's screen while you are connected.", border) {
                    border = it; store.screenBorder = it
                }
                Spacer(Modifier.height(16.dp))
                Toggle("Arrow on both sides", "The PC's pointer becomes a blue arrow, too. Off: the PC shows no pointer while you are connected.", arrowOnPc) {
                    arrowOnPc = it; store.arrowOnPc = it
                }
                Spacer(Modifier.height(16.dp))
                Toggle("Floating button", "One small button instead of the button bar. Tap it, or hold it and slide to a choice.", floating) {
                    floating = it; store.floatingButton = it
                }
                Spacer(Modifier.height(12.dp))
                Note("Changes apply from the next connection.")
            }
            Section("Mouse") {
                PointerSettings(feel, { feel = it; store.pointerFeel = it })
                Note("Arrow speed is for the trackpad. You can also change this during a session, under More, Mouse speed.")
                Spacer(Modifier.height(8.dp))
                Note("A keyboard or mouse connected to this phone also controls the PC.")
            }
            Section("Server") {
                Note("The server helps this phone find your PC. Both must use the same one.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it.trim() },
                    label = { Text("Address") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    label = { Text("Key") },
                    supportingText = { Text("Leave empty for the public server") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    colors = mainButton(), onClick = {
                        ConnectionManager.rendezvousHost = host
                        ConnectionManager.serverKey = key
                        store.serverHost = host
                        store.serverKey = key
                        onBack()
                    },
                    enabled = changed && host.isNotBlank(),
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Save server") }
                TextButton(
                    onClick = { host = RustDeskProtocolEngine.DEFAULT_RENDEZVOUS; key = "" },
                    enabled = host != RustDeskProtocolEngine.DEFAULT_RENDEZVOUS || key.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Fill in the public server") }
            }
            Section("About") {
                Text("Ultra Remote $version", style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(12.dp))
                UpdateSettings(update, lookForUpdates, { lookForUpdates = it; store.lookForUpdates = it }, { AppUpdater.check(context) }, { AppUpdater.install(context) })
                Spacer(Modifier.height(12.dp))
                Note("Free software under the GNU AGPL v3. Works with RustDesk and uses parts of it; not made or supported by RustDesk.")
            }
        }
    }
}

@Composable
fun UpdateSettings(state: UpdateState, looking: Boolean, onLooking: (Boolean) -> Unit, onCheck: () -> Unit, onUpdate: () -> Unit) {
    Toggle("Look for new versions", "Asks our GitHub page now and then. Nothing is installed until you tap Update.", looking, onLooking)
    Spacer(Modifier.height(12.dp))
    when (state) {
        is UpdateState.Ready, is UpdateState.Loading, is UpdateState.Installing -> UpdateCard(state, onUpdate)
        else -> {
            OutlinedButton(
                onClick = onCheck, enabled = state !is UpdateState.Checking,
                shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
            ) { Text(if (state is UpdateState.Checking) "Checking" else "Check for a new version") }
            if (state is UpdateState.Newest) Note("You have the newest version.")
            if (state is UpdateState.CheckFailed) Note(state.problem)
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().padding(bottom = 20.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxWidth().padding(20.dp), content = content)
        }
    }
}

@Composable
private fun Toggle(title: String, note: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Note(note)
        }
        Switch(checked = on, onCheckedChange = null)
    }
}

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(top = 2.dp),
)
