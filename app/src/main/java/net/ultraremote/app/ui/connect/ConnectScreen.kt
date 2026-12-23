package net.ultraremote.app.ui.connect

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import net.ultraremote.app.connection.ConnectionManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectScreen(
    onConnect: (partnerId: String) -> Unit,
    onOpenSettings: () -> Unit,
    vm: ConnectViewModel = viewModel(),
) {
    val partnerId by vm.partnerId.collectAsStateWithLifecycle()
    val password by vm.password.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ultra Remote") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(8.dp))
            Text(
                "Control a Windows PC with its Partner ID and password.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(20.dp))

            OutlinedTextField(
                value = partnerId,
                onValueChange = vm::onPartnerIdChange,
                label = { Text("Partner ID") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = vm::onPasswordChange,
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            OutlinedButton(
                onClick = {
                    if (vm.canConnect) {
                        vm.remember(partnerId)
                        ConnectionManager.offerPassword(password)
                        onConnect(partnerId)
                    }
                },
                enabled = vm.canConnect,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Connect") }

            Spacer(Modifier.height(24.dp))
            Text("Recent connections", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))

            if (recent.isEmpty()) {
                Text(
                    "No recent connections yet",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(recent, key = { it.partnerId }) { conn ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ListItem(
                                    leadingContent = {
                                        Icon(Icons.Filled.Computer, contentDescription = null)
                                    },
                                    headlineContent = { Text(conn.partnerId) },
                                    supportingContent = {
                                        if (conn.alias.isNotBlank()) Text(conn.alias)
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            vm.pick(conn) // fills the ID; the password is still needed
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
