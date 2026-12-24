package net.ultraremote.app.ui.remote

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.FilledIconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.domain.model.SessionStatus

/** Stays on screen during a call, so that nobody forgets an open microphone. */
@Composable
fun CallBar(status: SessionStatus, onMicrophoneOff: (Boolean) -> Unit, onHangUp: () -> Unit) {
    val talking = status.call == CallState.TALKING
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!talking) Icon(Icons.Filled.Call, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(
                if (talking) timeSince(status.callSince) else "Waiting for someone at the PC to accept",
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f, fill = false).padding(horizontal = 8.dp),
            )
            if (talking) FilledIconToggleButton(
                checked = status.microphoneOff, onCheckedChange = onMicrophoneOff,
            ) {
                if (status.microphoneOff) Icon(Icons.Filled.MicOff, "Switch the microphone on")
                else Icon(Icons.Filled.Mic, "Switch the microphone off")
            }
            FilledIconButton(
                onClick = onHangUp,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Icon(Icons.Filled.CallEnd, "Hang up") }
        }
    }
}
