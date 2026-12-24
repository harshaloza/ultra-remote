package net.ultraremote.app.ui.remote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BorderOuter
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardCommandKey
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewStream
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import net.ultraremote.app.clipboard.PhonePictures
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.data.RecentConnectionsStore
import net.ultraremote.app.data.SettingsStore
import net.ultraremote.app.domain.model.CallState
import net.ultraremote.app.domain.model.PictureQuality
import net.ultraremote.app.domain.model.ScreenSize
import net.ultraremote.app.domain.model.SessionOptions
import net.ultraremote.app.domain.model.SessionState
import net.ultraremote.app.domain.model.SessionStatus
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.input.PointerFeel
import net.ultraremote.app.record.RecordingState
import net.ultraremote.app.service.SessionService
import net.ultraremote.app.terminal.CommandLine
import net.ultraremote.app.ui.LimitedText
import net.ultraremote.app.ui.connect.groupedId
import net.ultraremote.app.ui.theme.Motion

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteScreen(
    partnerId: String,
    onDisconnect: () -> Unit,
    vm: RemoteViewModel = viewModel(),
    /** The PC whose home screen icon was tapped while this screen was open. */
    tapped: String? = null,
    onTappedDone: () -> Unit = {},
) {
    val status by vm.status.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val connected = status.state == SessionState.CONNECTED
    var trackpad by rememberSaveable { mutableStateOf(true) }
    var keyboardOpen by remember { mutableStateOf(false) }
    var panel by rememberSaveable { mutableStateOf<Panel?>(null) }
    LaunchedEffect(keyboardOpen) { if (keyboardOpen) panel = null } // no room for both

    val context = LocalContext.current
    val settings = remember { SettingsStore(context) }
    val share = remember { settings.shareClipboard }
    val sound by vm.sound.collectAsStateWithLifecycle()

    LaunchedEffect(partnerId) {
        // Sound would compete with the picture for a slow link, so on mobile data it waits to be asked for.
        vm.connect(partnerId, SessionOptions(settings.sound && !ConnectionManager.onMeteredNetwork(), share, settings.screenBorder, settings.arrowOnPc))
    }
    if (share) SharedClipboard(
        connected, vm.copiedOnPc, vm::sendCopied,
        maxPicture = { PhonePictures.limit(ConnectionManager.onMeteredNetwork()) }, tell = { vm.tell(Notice(it)) },
    )

    // Asked once, on the first connection; the session works either way.
    val askToNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(connected) {
        if (connected && Build.VERSION.SDK_INT >= 33 && !settings.askedToNotify) {
            settings.askedToNotify = true
            askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    // Follows the status itself, not what is drawn: drawing pauses while another app is in front.
    LaunchedEffect(vm) {
        vm.status.map { it.state to (it.call != CallState.NONE) }.distinctUntilChanged().collect { (state, inCall) ->
            when (state) {
                SessionState.CONNECTED -> SessionService.start(context, if (inCall) SessionService.Doing.CALL else SessionService.Doing.SESSION)
                SessionState.CODE_NEEDED -> SessionService.start(context, SessionService.Doing.WAITING_FOR_CODE)
                SessionState.RECONNECTING -> Unit // Android may refuse to start it again from the background
                else -> SessionService.stop(context)
            }
        }
    }
    DisposableEffect(vm) { onDispose { SessionService.stop(context) } }
    // Next time the list can show the PC's name instead of only its ID.
    LaunchedEffect(status.hostName) {
        if (status.hostName.isNotBlank()) RecentConnectionsStore(context).remember(partnerId, status.hostName)
    }
    val activity = context as? Activity
    DisposableEffect(activity, LocalConfiguration.current) {
        val bars = activity?.window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val before = bars?.isAppearanceLightStatusBars ?: false
        bars?.isAppearanceLightStatusBars = false // white symbols on the black around the picture
        onDispose { bars?.isAppearanceLightStatusBars = before }
    }
    var filesOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var chatOpen by rememberSaveable { mutableStateOf(false) }
    var commandsOpen by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val unread by vm.unreadChat.collectAsStateWithLifecycle()
    var floating by remember { mutableStateOf(settings.floatingButton) }
    var place by remember { mutableStateOf(ButtonPlace(settings.floatingRight, settings.floatingDown)) }
    val openFiles = { keyboardOpen = false; filesOpen = true }
    val openCommands = { keyboardOpen = false; commandsOpen = true }
    val openChat = { keyboardOpen = false; filesOpen = false; commandsOpen = false; chatOpen = true }
    LaunchedEffect(chatOpen) { vm.setChatOpen(chatOpen) }
    val recording by vm.recording.collectAsStateWithLifecycle()
    // Android 9 and older ask where to save, because an app may not choose for itself there.
    val placeForScreenshot = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { vm.saveScreenshot(it) }
    val placeForRecording = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/webm")) {
        if (it != null) vm.startRecording(it)
    }
    val takeScreenshot = { vm.screenshot(placeForScreenshot::launch) }
    val record = { if (Build.VERSION.SDK_INT >= 29) vm.startRecording() else placeForRecording.launch(vm.recordingName()) }
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) vm.call() else vm.tell(Notice("A call needs the microphone. Allow it for Ultra Remote in the phone's settings."))
    }
    val call = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.call()
        else askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
    }
    val inCall = status.call != CallState.NONE
    val open = { which: Panel -> keyboardOpen = false; panel = which }
    var feel by remember { mutableStateOf(settings.pointerFeel) }
    val useFloating = { on: Boolean -> floating = on; settings.floatingButton = on }
    val useArrow = { on: Boolean -> vm.setArrowOnPc(on); settings.arrowOnPc = on }
    val useBorder = { on: Boolean -> vm.setBorder(on); settings.screenBorder = on }
    PhysicalKeys(
        on = connected && status.controlAllowed && !filesOpen && !chatOpen && !commandsOpen, vm.physicalKeyboard, vm.mouse,
    )
    if (menuOpen && connected) SessionMenu(
        status, vm, recording.active, unread,
        onScreenshot = takeScreenshot,
        onRecord = record,
        onChat = openChat,
        onFiles = openFiles,
        floating = floating,
        onFloating = useFloating,
        onShortcuts = { open(Panel.SHORTCUTS) },
        onMouseSpeed = { open(Panel.MOUSE_SPEED) },
        onCall = call,
        onCommandLine = openCommands,
        onBorder = useBorder,
        onArrow = useArrow,
        onClose = { menuOpen = false },
    )
    val messages = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.notices.collectLatest { notice ->
            val action = if (notice.chat) "Reply" else notice.saved?.let { "Open" }
            val answer = messages.showSnackbar(notice.text.shortened(), action, duration = SnackbarDuration.Long)
            if (answer == SnackbarResult.ActionPerformed) if (notice.chat) openChat() else runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, notice.saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure { messages.showSnackbar("No app on this phone can open it") }
        }
    }
    val files by vm.files.state.collectAsStateWithLifecycle()
    var sizing by remember { mutableStateOf(false) }
    if (sizing && connected) ScreenSizeDialog(
        status.sizes, status.normalSize, ScreenSize(status.remoteWidth, status.remoteHeight),
        onChoose = { vm.setScreenSize(it); sizing = false }, onClose = { sizing = false },
    )
    var askToEnd by remember { mutableStateOf(false) }
    val end = {
        vm.disconnect()
        onDisconnect()
    }
    LaunchedEffect(tapped) {
        if (tapped == null) return@LaunchedEffect
        val over = vm.status.value.state.let { it == SessionState.FAILED || it == SessionState.DISCONNECTED }
        if (over) return@LaunchedEffect end() // the first screen then opens that PC
        if (tapped != partnerId) vm.tell(Notice("End this session first, then open the other PC"))
        onTappedDone()
    }
    BackHandler(enabled = files.busy) { askToEnd = true }
    if (askToEnd) AlertDialog(
        onDismissRequest = { askToEnd = false },
        title = { Text("End the session?") },
        text = { Text("Files are still being copied. If you keep this app open, you can continue them the next time you connect.") },
        confirmButton = { TextButton(onClick = end) { Text("End", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { askToEnd = false }) { Text("Cancel") } },
    )
    LifecycleStartEffect(vm) {
        vm.setAway(false)
        onStopOrDispose { vm.setAway(true) }
    }

    // Closing the phone keyboard with Back must also switch the Keys button off.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) keyboardOpen = false
        imeWasVisible = imeVisible
    }

    val bars = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(bars)) {
        // Portrait has room to spare, so everything moves above the phone keyboard. In landscape
        // the keyboard covers half the screen; the picture slides up instead of shrinking.
        val keyRow = connected && keyboardOpen
        val covered = if (!landscape || !keyRow) 0 else with(LocalDensity.current) {
            (WindowInsets.ime.getBottom(this) - bars.getBottom(this)).coerceAtLeast(0) + KEY_ROW_SIZE.roundToPx()
        }
        val barSize = if (floating) 0.dp else TOOLBAR_SIZE
        // Beside or below the picture, so that the PC can be watched while using it.
        val shown = panel.takeIf { !keyboardOpen && connected && status.controlAllowed }
        val room = if (landscape) {
            Modifier.padding(end = barSize + if (shown != null) PANEL_WIDTH else 0.dp)
        } else {
            Modifier.imePadding().padding(bottom = barSize + if (keyRow) KEY_ROW_SIZE else if (shown != null) PANEL_HEIGHT else 0.dp)
        }
        // One Box for the picture in both orientations, so rotating doesn't recreate the video surface.
        Box(Modifier.fillMaxSize().then(room), contentAlignment = Alignment.Center) {
            RemotePicture(status, recording, partnerId, vm, trackpad, feel, covered, atTop = !landscape, onLeave = end)
            SnackbarHost(messages, Modifier.align(Alignment.BottomCenter))
        }
        if (connected) KeyboardCapture(keyboardOpen, vm.keyboard)

        val control = connected && status.controlAllowed
        val switchSound = {
            vm.setSound(!sound)
            if (!ConnectionManager.onMeteredNetwork()) settings.sound = !sound
        }
        val endOrAsk = { if (files.busy) askToEnd = true else end() }
        val buttons: @Composable (Modifier) -> Unit = { part ->
            ToolbarButton(
                part,
                if (trackpad) Icons.Filled.Mouse else Icons.Filled.TouchApp,
                if (trackpad) "Trackpad" else "Touch",
                enabled = control,
            ) { trackpad = !trackpad }
            ToolbarButton(part, Icons.Filled.Keyboard, "Keys", enabled = control) { keyboardOpen = !keyboardOpen }
            ToolbarButton(
                part,
                if (sound) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                if (sound) "Sound" else "Muted",
                enabled = connected && status.soundAllowed && status.call != CallState.TALKING,
                onClick = switchSound,
            )
            ToolbarButton(part, Icons.Filled.Tune, "More", enabled = connected, unread = unread) { menuOpen = true }
            ToolbarButton(part, Icons.Filled.PowerSettingsNew, "End", onClick = endOrAsk)
        }
        val panelPlace =
            if (landscape) Modifier.align(Alignment.CenterEnd).padding(end = barSize).width(PANEL_WIDTH).fillMaxHeight()
            else Modifier.align(Alignment.BottomCenter).padding(bottom = barSize).fillMaxWidth().height(PANEL_HEIGHT)
        when (shown) {
            Panel.SHORTCUTS -> ShortcutPanel(vm.keyboard::press, onClose = { panel = null }, panelPlace)
            Panel.MOUSE_SPEED -> PointerPanel(feel, { feel = it; settings.pointerFeel = it }, onClose = { panel = null }, panelPlace)
            null -> Unit
        }
        val bar = Modifier.background(MaterialTheme.colorScheme.surfaceContainer)
        if (landscape) {
            if (!floating) Column(
                bar.align(Alignment.CenterEnd).fillMaxHeight().width(TOOLBAR_SIZE),
                verticalArrangement = Arrangement.SpaceEvenly,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { buttons(Modifier.weight(1f).fillMaxWidth()) }
            if (keyRow) {
                SpecialKeys(vm.keyboard, Modifier.align(Alignment.BottomCenter).imePadding().height(KEY_ROW_SIZE))
            }
        } else {
            Column(Modifier.align(Alignment.BottomCenter).imePadding()) {
                if (keyRow) SpecialKeys(vm.keyboard, Modifier.height(KEY_ROW_SIZE))
                if (!floating) Row(
                    bar.fillMaxWidth().height(TOOLBAR_SIZE),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) { buttons(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
        if (floating) FloatingMenu(
            listOf(
                MenuItem(
                    "Screen", Icons.Filled.Monitor, connected,
                    children = listOf(
                        MenuItem("Sharp", Icons.Filled.HighQuality, on = status.quality == PictureQuality.SHARP) { vm.setQuality(PictureQuality.SHARP) },
                        MenuItem("Balanced", Icons.Filled.Balance, on = status.quality == PictureQuality.BALANCED) { vm.setQuality(PictureQuality.BALANCED) },
                        MenuItem("Fast", Icons.Filled.Speed, on = status.quality == PictureQuality.FAST) { vm.setQuality(PictureQuality.FAST) },
                        MenuItem("Size", Icons.Filled.AspectRatio, status.sizes.size > 1 && control && !recording.active) { sizing = true },
                    ) + (
                        // The ring has seven places, and choosing a screen matters more.
                        if (status.displays.size > 2 || !status.borderSupported) emptyList()
                        else listOf(MenuItem("Border", Icons.Filled.BorderOuter, status.borderAllowed, on = status.borderOn && status.borderAllowed) { useBorder(!status.borderOn) })
                    ) + if (status.displays.size < 2) emptyList() else status.displays.indices.take(MAX_SCREENS).map { i ->
                        MenuItem("Screen ${i + 1}", Icons.Filled.Monitor, on = i == status.currentDisplay) { vm.showDisplay(i) }
                    },
                ),
                MenuItem(
                    "Input", Icons.Filled.TouchApp, control,
                    children = listOf(
                        MenuItem("Trackpad", Icons.Filled.Mouse, on = trackpad) { trackpad = true },
                        MenuItem("Touch", Icons.Filled.TouchApp, on = !trackpad) { trackpad = false },
                        MenuItem("Shortcuts", Icons.Filled.KeyboardCommandKey, on = shown == Panel.SHORTCUTS) { open(Panel.SHORTCUTS) },
                        MenuItem("Speed", Icons.Filled.Speed, on = shown == Panel.MOUSE_SPEED) { open(Panel.MOUSE_SPEED) },
                        MenuItem("Command", Icons.Filled.Terminal, status.commandLineSupported, onClick = openCommands),
                    ) + if (!status.borderSupported) emptyList()
                    else listOf(MenuItem("PC arrow", Icons.Filled.NearMe, on = status.arrowOnPc) { useArrow(!status.arrowOnPc) }),
                ),
                MenuItem("Keys", Icons.Filled.Keyboard, control, on = keyRow) { keyboardOpen = !keyboardOpen },
                MenuItem("Files", Icons.Filled.Folder, connected && status.filesAllowed, onClick = openFiles),
                MenuItem("Chat", Icons.AutoMirrored.Filled.Chat, connected, unread = unread, onClick = openChat),
                MenuItem(
                    "Actions", Icons.Filled.Bolt, connected,
                    children = listOf(
                        MenuItem(
                            if (sound) "Mute" else "Sound on",
                            if (sound) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                            status.soundAllowed && status.call != CallState.TALKING, onClick = switchSound,
                        ),
                        MenuItem("Screenshot", Icons.Filled.PhotoCamera, status.videoShown, onClick = takeScreenshot),
                        if (recording.active) MenuItem("Stop", Icons.Filled.Stop, onClick = vm::stopRecording)
                        else MenuItem("Record", Icons.Filled.FiberManualRecord, status.videoShown && status.recordingAllowed, onClick = record),
                        MenuItem(
                            "Privacy", Icons.Filled.VisibilityOff, status.privacyOn || (status.privacySupported && status.privacyAllowed), on = status.privacyOn,
                        ) { vm.setPrivacy(!status.privacyOn) },
                        if (inCall) MenuItem("Hang up", Icons.Filled.CallEnd, on = true, onClick = vm::hangUp)
                        else MenuItem("Call", Icons.Filled.Call, noCall(status) == null, onClick = call),
                        MenuItem("Show bar", Icons.Filled.ViewStream) { useFloating(false) },
                        MenuItem("More", Icons.Filled.Tune) { menuOpen = true },
                    ),
                ),
                MenuItem("End", Icons.Filled.PowerSettingsNew, ends = true, onClick = endOrAsk),
            ),
            place,
            onPlace = { place = it; settings.floatingRight = it.right; settings.floatingDown = it.down },
            Modifier.imePadding().padding(
                bottom = if (keyRow) KEY_ROW_SIZE else if (shown != null && !landscape) PANEL_HEIGHT else 0.dp,
                end = if (shown != null && landscape) PANEL_WIDTH else 0.dp,
            ),
        )
    }
    // Drawn over the picture, which stays as it is underneath.
    AnimatedVisibility(filesOpen && connected, enter = Motion.rise, exit = Motion.sink) { FilesScreen(vm, onClose = { filesOpen = false }) }
    // Also stays when the connection is lost: what it showed can still be read and copied.
    val commands by vm.commandLine.state.collectAsStateWithLifecycle()
    AnimatedVisibility(commandsOpen && (connected || commands.phase != CommandLine.Phase.NONE), enter = Motion.rise, exit = Motion.sink) {
        CommandLineScreen(status.hostName, vm.commandLine, vm.commandKeyboard, connected, onClose = { commandsOpen = false })
    }
    // Stays when the connection is lost, so what was said can still be read.
    val lines by vm.chat.collectAsStateWithLifecycle()
    AnimatedVisibility(chatOpen && (connected || lines.isNotEmpty()), enter = Motion.rise, exit = Motion.sink) {
        ChatScreen(status.hostName, lines, connected, draft, onDraft = { draft = it }, onSend = vm::say, onClose = { chatOpen = false })
    }
}

/** @param covered pixels at the bottom hidden by the phone keyboard and key row. */
@Composable
private fun RemotePicture(
    status: SessionStatus,
    recording: RecordingState,
    partnerId: String,
    vm: RemoteViewModel,
    trackpad: Boolean,
    feel: PointerFeel,
    covered: Int,
    atTop: Boolean,
    onLeave: () -> Unit,
) {
    val failed = status.state == SessionState.FAILED || status.state == SessionState.DISCONNECTED
    val lost = status.state == SessionState.RECONNECTING
    // The last picture stays while the connection is being brought back.
    if ((status.state == SessionState.CONNECTED || lost) && status.remoteWidth > 0 && status.remoteHeight > 0) {
        val pointer by vm.mouse.position.collectAsStateWithLifecycle()
        val files by vm.files.state.collectAsStateWithLifecycle()
        val haptics = LocalHapticFeedback.current
        val view = remember { Viewport() }
        // Clipped, so a zoomed picture doesn't run under the status bar and buttons.
        BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
            view.resize(
                Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat()),
                covered.toFloat(), status.remoteWidth, status.remoteHeight, atTop,
            )
            val pad by rememberUpdatedState(trackpad)
            val newestFeel by rememberUpdatedState(feel)
            // The view follows the pointer on the trackpad, and while the phone keyboard hides part of it.
            var mouseInUse by remember { mutableStateOf(false) }
            LaunchedEffect(pointer, covered, trackpad) {
                // A real mouse moves the picture only at the edges; anything else would pull it from under the arrow.
                if ((trackpad || covered > 0) && !mouseInUse) pointer?.let { view.reveal(it.x, it.y) }
            }
            AndroidView(
                // Laid out by hand: a zoomed picture is larger than the space it is shown in.
                modifier = Modifier.layout { measurable, limits ->
                    val f = view.frame
                    val picture = measurable.measure(Constraints.fixed(f.width.roundToInt(), f.height.roundToInt()))
                    layout(limits.maxWidth, limits.maxHeight) { picture.place(f.left.roundToInt(), f.top.roundToInt()) }
                },
                factory = { context ->
                    SurfaceView(context).apply {
                        keepScreenOn = true
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(h: SurfaceHolder) = vm.setVideoSurface(h.surface)
                            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) = Unit
                            override fun surfaceDestroyed(h: SurfaceHolder) = vm.setVideoSurface(null)
                        })
                    }
                },
            )
            val touch = if (!status.controlAllowed || lost) Modifier else Modifier.pointerInput(vm) {
                remoteGestures(vm.mouse, { pad }, { newestFeel }, view) {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }.pointerInput(vm) { realMouse(vm.mouse, view) { mouseInUse = it } }
                // Our own arrow is there already.
                .pointerHoverIcon(PointerIcon(android.view.PointerIcon.TYPE_NULL))
            if (lost && status.videoShown) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.75f)))
            Canvas(Modifier.fillMaxSize().then(touch)) {
                val p = pointer ?: return@Canvas
                if (!status.videoShown || lost) return@Canvas
                pointerArrow(view.frame.toPhone(p.x, p.y))
            }
            val notice = when {
                lost -> null
                !status.controlAllowed -> "View only: the PC doesn't allow control"
                status.adminQuestionOpen ->
                    "Windows is asking for permission on the PC. Someone has to answer it there."
                status.adminWindowInFront ->
                    "Windows is blocking your clicks, because a program with administrator rights is in front. " +
                        "Someone at the PC has to close it or switch to another window."
                files.transfers.any { it.state == TransferState.ASKING } ->
                    "The PC already has files you are sending. Open More, then Files, to choose."
                else -> null
            }
            Column(
                // Below the picture when there is room, so it hides nothing.
                Modifier.align(Alignment.TopCenter).offset {
                    val below = view.frame.run { top + height }.roundToInt()
                    IntOffset(0, if (atTop && constraints.maxHeight - below > NOTICE_ROOM.roundToPx()) below else 0)
                }.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (notice != null) Text(
                    notice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.widthIn(max = 480.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
                if (status.call != CallState.NONE) CallBar(status, vm::setMicrophoneOff, vm::hangUp)
                if (recording.active) RecordingTimer(recording.since, onStop = vm::stopRecording)
            }
        }
        if (status.videoShown && !lost) return
    }
    if (status.state == SessionState.CODE_NEEDED) {
        CodeForm(status.message.ifBlank { null }, status.checkingCode, vm::sendCode)
        return
    }
    Column(Modifier.padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (failed) {
            Icon(
                Icons.Filled.LinkOff, contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp),
            )
        } else {
            CircularProgressIndicator()
        }
        Spacer(Modifier.height(20.dp))
        Text(
            when {
                failed -> "Not connected"
                lost -> "Reconnecting"
                status.state == SessionState.CONNECTED -> "Waiting for the picture"
                else -> "Connecting to ${groupedId(partnerId)}"
            },
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        val detail = status.message.takeIf { it.isNotBlank() && status.state != SessionState.CONNECTED }
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (failed) {
            FilledTonalButton(onClick = onLeave, modifier = Modifier.padding(top = 20.dp)) { Text("Back to your PCs") }
        }
    }
}

@Composable
private fun ToolbarButton(modifier: Modifier, icon: ImageVector, label: String, enabled: Boolean = true, unread: Int = 0, onClick: () -> Unit) {
    TextButton(
        onClick = onClick, modifier = modifier, enabled = enabled, contentPadding = PaddingValues(horizontal = 1.dp, vertical = 6.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
    ) {
        // Every button has the same share of the bar, and no label may push the last one, End, off it.
        LimitedText(1.2f) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BadgedBox({
                    if (unread > 0) Badge(Modifier.semantics { contentDescription = "New messages: $unread" }) { Text(few(unread)) }
                }) { Icon(icon, contentDescription = null) }
                Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** For the small red mark, which has no room for a long number. */
fun few(n: Int) = if (n > 99) "99+" else "$n"

/** A long message would fill the screen; the chat has all of it. */
private fun String.shortened() = if (length <= 200) this else take(200).trimEnd() + "…"

/** Minutes and seconds, kept up to date. */
@Composable
fun timeSince(since: Long?): String {
    var now by remember { mutableStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (since != null) {
            now = SystemClock.elapsedRealtime()
            delay(1_000 - (now - since).mod(1_000L))
        }
    }
    val seconds = if (since == null) 0 else ((now - since) / 1000).coerceAtLeast(0)
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60) else "%d:%02d".format(seconds / 60, seconds % 60)
}

/** Shows that a recording runs, and stops it. */
@Composable
fun RecordingTimer(since: Long?, onStop: () -> Unit) {
    Surface(
        onClick = onStop,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.semantics { contentDescription = "Stop recording" },
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.FiberManualRecord, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
            Text(
                timeSince(since) + "  Stop",
                style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

private val TOOLBAR_SIZE = 80.dp
private val KEY_ROW_SIZE = 48.dp
private val PANEL_HEIGHT = 300.dp
private val PANEL_WIDTH = 248.dp

/** What can be open next to the picture. */
private enum class Panel { SHORTCUTS, MOUSE_SPEED }

private val NOTICE_ROOM = 120.dp
/** More don't fit in the ring; the menu under More has them all. */
private const val MAX_SCREENS = 3
