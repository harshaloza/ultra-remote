package net.ultraremote.app.ui.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import net.ultraremote.app.domain.model.ScreenSize

/** Lets the user choose one of the sizes that the PC's screen can have. */
@Composable
fun ScreenSizeDialog(all: List<ScreenSize>, normal: ScreenSize?, now: ScreenSize, onChoose: (ScreenSize) -> Unit, onClose: () -> Unit) {
    val (fitting, others) = remember(all, normal) { ScreenSize.choices(all, normal) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Screen size") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("A smaller size makes text and buttons larger. The PC goes back to its normal size when you disconnect.")
                Spacer(Modifier.height(8.dp))
                fitting.forEach { Size(it, it == now, it == normal, onChoose) }
                if (others.isNotEmpty()) {
                    Text(
                        "Another shape than the PC's screen", style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                    others.forEach { Size(it, it == now, it == normal, onChoose) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

@Composable
private fun Size(size: ScreenSize, chosen: Boolean, normal: Boolean, onChoose: (ScreenSize) -> Unit) = Row(
    Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton) { onChoose(size) }.heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    RadioButton(selected = chosen, onClick = null)
    Text(size.toString(), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp).weight(1f))
    if (normal) Text("Normal", style = MaterialTheme.typography.bodyMedium)
}
