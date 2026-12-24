package net.ultraremote.app.ui.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.KeyboardController
import net.ultraremote.app.input.RemoteKey

/**
 * Invisible field that receives the phone keyboard and forwards each change to the PC.
 * It always holds some filler, so Backspace has something to delete and is noticed. The password
 * type turns off suggestions and stops the phone keyboard from learning what is typed.
 */
@Composable
fun KeyboardCapture(open: Boolean, keyboard: KeyboardController) {
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    var field by remember { mutableStateOf(filler()) }

    LaunchedEffect(open) {
        if (open) {
            field = filler()
            focus.requestFocus()
            ime?.show()
        } else {
            ime?.hide()
            focusManager.clearFocus()
        }
    }
    BasicTextField(
        value = field,
        onValueChange = { new ->
            keyboard.textChanged(field.text, new.text)
            val refill = new.text.length < FILLER / 2 || new.text.length > MAX_TEXT
            field = if (refill) filler() else new.copy(selection = TextRange(new.text.length))
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        modifier = Modifier.size(1.dp).alpha(0f).focusRequester(focus),
    )
}

/** Keys a phone keyboard doesn't have. Ctrl, Alt and Shift stay on for the next key. */
@Composable
fun SpecialKeys(keyboard: KeyboardController, modifier: Modifier = Modifier, commandLine: Boolean = false) {
    val held by keyboard.held.collectAsStateWithLifecycle()
    Row(
        modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
            .horizontalScroll(rememberScrollState())
    ) {
        @Composable
        fun key(label: String, on: Boolean = false, action: () -> Unit) {
            TextButton(onClick = action) {
                Text(label, color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
        if (commandLine) {
            key("Tab") { keyboard.key(RemoteKey.TAB) }
            // Stops the running command, so it has a key of its own.
            key("Ctrl+C") { keyboard.press(InputEvent.Shortcut('c', setOf(InputEvent.Modifier.CTRL))) }
            // Up and down go through the earlier commands.
            for ((label, k) in ARROWS) key(label) { keyboard.key(k) }
            key("Esc") { keyboard.key(RemoteKey.ESCAPE) }
        } else {
            key("Esc") { keyboard.key(RemoteKey.ESCAPE) }
            key("Tab") { keyboard.key(RemoteKey.TAB) }
        }
        for ((label, m) in MODIFIERS) key(label, on = m in held) { keyboard.toggle(m) }
        if (!commandLine) {
            key("Win") { keyboard.key(RemoteKey.WINDOWS) }
            for ((label, k) in ARROWS) key(label) { keyboard.key(k) }
        }
        for ((label, k) in KEYS) key(label) { keyboard.key(k) }
    }
}

private val MODIFIERS = listOf(
    "Ctrl" to InputEvent.Modifier.CTRL,
    "Alt" to InputEvent.Modifier.ALT,
    "Shift" to InputEvent.Modifier.SHIFT,
)
private val ARROWS = listOf("←" to RemoteKey.LEFT, "↑" to RemoteKey.UP, "↓" to RemoteKey.DOWN, "→" to RemoteKey.RIGHT)
private val KEYS = listOf(
    "Del" to RemoteKey.DELETE, "Home" to RemoteKey.HOME, "End" to RemoteKey.END,
    "PgUp" to RemoteKey.PAGE_UP, "PgDn" to RemoteKey.PAGE_DOWN, "F5" to RemoteKey.F5, "F11" to RemoteKey.F11,
)

private const val FILLER = 40
private const val MAX_TEXT = 1_000
private fun filler() = TextFieldValue("x".repeat(FILLER), TextRange(FILLER))
