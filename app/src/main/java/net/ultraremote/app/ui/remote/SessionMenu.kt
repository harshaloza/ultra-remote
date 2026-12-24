package net.ultraremote.app.ui.remote

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.BorderOuter
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionStatus

/** Whether the menu is on its way out. */
private val LocalClosing = compositionLocalOf<() -> Boolean> { { false } }

private enum class Confirm { LOCK, RESTART }

/** Everything for a running session that doesn't need a button of its own on screen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionMenu(
    status: SessionStatus,
    vm: RemoteViewModel,
    recording: Boolean,
    unread: Int,
    onScreenshot: () -> Unit,
    onRecord: () -> Unit,
    onChat: () -> Unit,
    onFiles: () -> Unit,
    floating: Boolean = false,
    onFloating: (Boolean) -> Unit = {},
    onShortcuts: () -> Unit = {},
    onMouseSpeed: () -> Unit = {},
    onCall: () -> Unit = {},
    onCommandLine: () -> Unit = {},
    onBorder: (Boolean) -> Unit = {},
    onArrow: (Boolean) -> Unit = {},
    onClose: () -> Unit,
) {
    var sizing by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<Confirm?>(null) }

    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var closing by remember { mutableStateOf(false) }
    /** Lets the menu slide away. Until it is gone, further taps on it do nothing. */
    fun close() {
        if (closing) return
        closing = true
        scope.launch { sheet.hide() }.invokeOnCompletion { onClose() }
    }

    ModalBottomSheet(onDismissRequest = onClose, sheetState = sheet) {
        CompositionLocalProvider(LocalClosing provides { closing }) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(status.hostName.ifBlank { "Session" }, style = MaterialTheme.typography.titleLarge)
            Text(
                "${status.remoteWidth} × ${status.remoteHeight}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Heading("Picture")
            Choices(
                listOf("Sharp", "Balanced", "Fast"),
                chosen = status.quality.ordinal,
            ) { vm.setQuality(PictureQuality.entries[it]) }
            Text(
                when (status.quality) {
                    PictureQuality.SHARP -> "Clearest text. Needs a fast connection."
                    PictureQuality.BALANCED -> "Good for most connections."
                    PictureQuality.FAST -> "Less detail, but quicker and uses less data."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )

            if (status.displays.size > 1) {
                Heading("Screen")
                Choices(
                    status.displays.indices.map { "${it + 1}" },
                    chosen = status.currentDisplay,
                ) { vm.showDisplay(it); close() }
            }

            val changeable = status.sizes.size > 1
            Action(
                Icons.Filled.AspectRatio, "Screen size",
                note = when {
                    !changeable -> "The PC offers no other sizes"
                    recording -> "Stop recording first"
                    else -> "Now ${status.remoteWidth} × ${status.remoteHeight}. A smaller one makes text larger"
                },
                enabled = changeable && !recording && status.controlAllowed,
            ) { sizing = true }

            Heading("Buttons")
            Choices(listOf("Floating", "Bar"), chosen = if (floating) 0 else 1) { onFloating(it == 0); close() }

            Heading("Save to this phone")
            Action(Icons.Filled.PhotoCamera, "Take a screenshot", enabled = status.videoShown) { onScreenshot(); close() }
            if (recording) {
                Action(Icons.Filled.Stop, "Stop recording") { vm.stopRecording(); close() }
            } else {
                Action(
                    Icons.Filled.FiberManualRecord, "Record the screen",
                    note = if (status.recordingAllowed) "A video with sound, unless the sound is off" else "Switched off on the PC",
                    enabled = status.videoShown && status.recordingAllowed,
                ) { onRecord(); close() }
            }

            Heading("PC")
            val control = status.controlAllowed
            Action(
                Icons.AutoMirrored.Filled.Chat, "Chat",
                note = when (unread) {
                    0 -> "Write to the person at the PC"
                    1 -> "1 new message"
                    else -> "$unread new messages"
                },
            ) { onChat(); close() }
            val inCall = status.call != CallState.NONE
            Action(
                if (inCall) Icons.Filled.CallEnd else Icons.Filled.Call, if (inCall) "Hang up" else "Voice call",
                note = if (inCall) null else noCall(status) ?: "Talk to the person at the PC. They have to accept.",
                enabled = inCall || noCall(status) == null,
            ) { if (inCall) vm.hangUp() else onCall(); close() }
            Action(
                Icons.Filled.Folder, "Files",
                note = if (status.filesAllowed) "Send files to the PC or save its files here" else "Switched off on the PC",
                enabled = status.filesAllowed,
            ) { onFiles(); close() }
            Action(
                Icons.Filled.Terminal, "Command line",
                note = if (status.commandLineSupported) "Type Windows commands without using the PC's screen" else "This PC can't open one from here",
                enabled = status.commandLineSupported,
            ) { onCommandLine(); close() }
            Action(
                Icons.Filled.KeyboardCommandKey, "Shortcuts", note = "Copy, paste, switch windows and more", enabled = control,
            ) { onShortcuts(); close() }
            Action(
                Icons.Filled.VisibilityOff, if (status.privacyOn) "End the privacy screen" else "Privacy screen",
                note = when {
                    status.privacyOn -> "The PC's screen is covered now"
                    !status.privacySupported -> "This PC can't cover its screen"
                    !status.privacyAllowed -> "Switched off on the PC"
                    else -> "Covers the PC's screen and blocks its own keyboard and mouse"
                },
                enabled = status.privacyOn || (status.privacySupported && status.privacyAllowed),
            ) { vm.setPrivacy(!status.privacyOn); close() }
            Action(
                Icons.Filled.BorderOuter, if (status.borderOn && status.borderAllowed) "Hide the glowing border" else "Show the glowing border",
                note = when {
                    !status.borderSupported -> "Needs the newest Ultra Remote on the PC"
                    !status.borderAllowed -> "Switched off on the PC"
                    else -> "Around the PC's screen, while you are connected"
                },
                enabled = status.borderSupported && status.borderAllowed,
            ) { onBorder(!status.borderOn); close() }
            Action(
                Icons.Filled.Mouse, if (status.arrowOnPc && status.borderSupported) "Show the arrow only on this phone" else "Show the arrow on both sides",
                note = when {
                    !status.borderSupported -> "Needs the newest Ultra Remote on the PC"
                    status.arrowOnPc -> "The PC shows no pointer until you disconnect"
                    else -> "The PC's pointer becomes a blue arrow"
                },
                enabled = status.borderSupported,
            ) { onArrow(!status.arrowOnPc); close() }
            Action(Icons.Filled.Mouse, "Mouse speed", note = "Arrow, scrolling and its direction", enabled = control) { onMouseSpeed(); close() }
            Action(
                Icons.Filled.Speed, "Task Manager",
                // It runs as administrator: in front, it would block every click from this phone.
                note = if (status.signInScreenReachable) null else "Only works when Ultra Remote is installed on the PC",
                enabled = control && status.signInScreenReachable,
            ) { vm.taskManager(); close() }
            Action(
                Icons.Filled.Keyboard, "Ctrl + Alt + Del",
                note = if (status.signInScreenReachable) null else "Only works when Ultra Remote is installed on the PC",
                enabled = control && status.signInScreenReachable,
            ) { vm.ctrlAltDel(); close() }
            Action(Icons.Filled.Lock, "Lock the PC", enabled = control) { confirm = Confirm.LOCK }
            Action(
                Icons.Filled.RestartAlt, "Restart the PC",
                note = if (status.restartAllowed) null else "Switched off on the PC",
                enabled = control && status.restartAllowed,
                color = MaterialTheme.colorScheme.error,
            ) { confirm = Confirm.RESTART }
        } }
    }

    if (sizing) ScreenSizeDialog(
        status.sizes, status.normalSize, ScreenSize(status.remoteWidth, status.remoteHeight),
        onChoose = { vm.setScreenSize(it); close() }, onClose = { sizing = false },
    )

    confirm?.let { what ->
        val shutOut = if (status.signInScreenReachable) "" else
            " You won't be able to get back in from this phone until someone signs in at the PC, because Ultra Remote isn't installed there."
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(if (what == Confirm.LOCK) "Lock the PC?" else "Restart the PC?") },
            text = {
                Text((if (what == Confirm.LOCK) "Windows will ask for its password or PIN." else "It restarts right away, and unsaved work is lost.") + shutOut)
            },
            confirmButton = {
                TextButton(onClick = {
                    if (what == Confirm.LOCK) vm.lockPc() else vm.restartPc()
                    close()
                }) { Text(if (what == Confirm.LOCK) "Lock" else "Restart", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

/** Why a call can't be started now, or null when it can. */
fun noCall(status: SessionStatus): String? = when {
    Build.VERSION.SDK_INT < 29 -> "Needs Android 10 or newer"
    !status.soundAllowed -> "Sound is switched off on the PC"
    // Their mouse is blocked, so nobody there could accept.
    status.privacyOn -> "End the privacy screen first"
    else -> null
}

@Composable
private fun Heading(text: String) = Text(
    text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Choices(labels: List<String>, chosen: Int, onChoose: (Int) -> Unit) {
    val closing = LocalClosing.current
    // Words don't fit side by side in large text or on a narrow phone.
    val narrow = LocalDensity.current.fontScale > 1.15f || LocalConfiguration.current.screenWidthDp < 360
    if (narrow && labels.any { it.length > 2 }) {
        Column(Modifier.selectableGroup()) {
            labels.forEachIndexed { i, label ->
                Row(
                    Modifier.fillMaxWidth().selectable(i == chosen, role = Role.RadioButton) { if (i != chosen && !closing()) onChoose(i) }.heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(i == chosen, onClick = null)
                    Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
                }
            }
        }
        return
    }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == chosen,
                onClick = { if (i != chosen && !closing()) onChoose(i) },
                shape = SegmentedButtonDefaults.itemShape(i, labels.size),
            ) { Text(label) }
        }
    }
}

@Composable
private fun Action(
    icon: ImageVector,
    label: String,
    note: String? = null,
    enabled: Boolean = true,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    val closing = LocalClosing.current
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { if (!closing()) onClick() }
            .heightIn(min = 52.dp).padding(vertical = 6.dp).alpha(if (enabled) 1f else 0.5f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = color)
        Column(Modifier.padding(start = 16.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}
