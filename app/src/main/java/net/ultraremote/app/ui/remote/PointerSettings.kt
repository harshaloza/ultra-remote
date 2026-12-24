package net.ultraremote.app.ui.remote

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import net.ultraremote.app.input.PointerFeel
import kotlin.math.roundToInt

/** During a session: below the picture, where every change can be tried at once. */
@Composable
fun PointerPanel(feel: PointerFeel, onChange: (PointerFeel) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) =
    SidePanel("Mouse speed", onClose, modifier) {
        PointerSettings(feel, onChange, Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 12.dp))
    }

@Composable
fun PointerSettings(feel: PointerFeel, onChange: (PointerFeel) -> Unit, modifier: Modifier = Modifier) = Column(modifier) {
    Speed("Arrow speed", feel.arrow) { onChange(feel.copy(arrow = it)) }
    Speed("Scroll speed", feel.scroll) { onChange(feel.copy(scroll = it)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(feel.reversed, role = Role.Switch, onValueChange = { onChange(feel.copy(reversed = it)) }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text("Reverse scrolling", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (feel.reversed) "Fingers up: the page goes down" else "Fingers up: the page goes up",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = feel.reversed, onCheckedChange = null)
    }
}

@Composable
private fun Speed(title: String, step: Int, onChange: (Int) -> Unit) {
    val name = NAMES[step.coerceIn(NAMES.indices)]
    Row(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Slider(
        value = step.toFloat(),
        onValueChange = { if (it.roundToInt() != step) onChange(it.roundToInt()) },
        valueRange = 0f..PointerFeel.GAINS.lastIndex.toFloat(),
        steps = PointerFeel.GAINS.size - 2,
        modifier = Modifier.semantics { contentDescription = title; stateDescription = name },
    )
}

private val NAMES = listOf("Slowest", "Slower", "A bit slower", "Normal", "A bit faster", "Faster", "Fastest")
