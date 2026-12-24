package net.ultraremote.app.ui.remote

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Asks for the PC's two-factor code, and sends it as soon as it is complete.
 *
 * @param problem what was wrong with the last one, if anything.
 */
@Composable
fun CodeForm(problem: String?, checking: Boolean, onCode: (String) -> Unit) {
    var code by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(checking) {
        if (!checking) {
            code = "" // the last one was wrong, and each is only good for half a minute
            focus.requestFocus()
        }
    }
    Column(
        Modifier.imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "Enter the 6-digit code",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        Text(
            "Open your authenticator app and find the code for this PC. You have about 3 minutes.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { typed ->
                // Pasted codes often have a space in the middle.
                val digits = typed.filter { it in '0'..'9' }.take(CODE_LENGTH)
                val complete = digits.length == CODE_LENGTH && digits != code
                code = digits
                if (complete && !checking) onCode(digits)
            },
            // Not disabled while checking: that would close the phone keyboard.
            readOnly = checking,
            singleLine = true,
            isError = problem != null && !checking,
            label = { Text("Code") },
            supportingText = { Text(if (checking) "Checking…" else problem.orEmpty()) },
            shape = MaterialTheme.shapes.medium,
            textStyle = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Number),
            modifier = Modifier.width(260.dp).focusRequester(focus),
        )
    }
}

private const val CODE_LENGTH = 6
