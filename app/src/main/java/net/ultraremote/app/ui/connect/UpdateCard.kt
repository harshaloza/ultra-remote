package net.ultraremote.app.ui.connect

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.ultraremote.app.ui.theme.mainButton
import net.ultraremote.app.update.Release
import net.ultraremote.app.update.UpdateState

/** Offers a newer version of this app. Nothing is shown while there is none. */
@Composable
fun UpdateCard(state: UpdateState, onUpdate: () -> Unit, modifier: Modifier = Modifier) {
    val release: Release = when (state) {
        is UpdateState.Ready -> state.release
        is UpdateState.Loading -> state.release
        is UpdateState.Installing -> state.release
        else -> return
    }
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Version ${release.version} is ready", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (state) {
                            is UpdateState.Loading -> "Downloading, ${(state.part * 100).toInt()}%"
                            is UpdateState.Installing -> "Installing. The app closes; then open it again."
                            is UpdateState.Ready -> state.problem ?: "${(release.bytes + 500_000) / 1_000_000} MB. Your PCs and settings stay."
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (state is UpdateState.Ready) Button(colors = mainButton(), onClick = onUpdate, shape = MaterialTheme.shapes.medium) { Text("Update") }
            }
            if (state is UpdateState.Loading) LinearProgressIndicator(progress = { state.part }, Modifier.fillMaxWidth().padding(top = 12.dp, end = 8.dp))
        }
    }
}
