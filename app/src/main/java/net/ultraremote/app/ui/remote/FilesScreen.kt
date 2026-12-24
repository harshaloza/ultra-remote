package net.ultraremote.app.ui.remote

import android.os.Build
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.mapNotNull
import net.ultraremote.app.files.FilesState
import net.ultraremote.app.files.PhoneStorage
import net.ultraremote.app.files.RemoteFile
import net.ultraremote.app.files.RemoteFiles
import net.ultraremote.app.files.Transfer
import net.ultraremote.app.files.TransferState
import net.ultraremote.app.files.safeFileName
import net.ultraremote.app.files.transferNews
import net.ultraremote.app.ui.FileName
import net.ultraremote.app.ui.twoLineBarHeight

/** Older versions of Android would need a permission for all files. */
private val SAVES_FOLDERS = Build.VERSION.SDK_INT >= 29

/** The PC's files: open folders, fetch files to the phone and send files from it. */
@Composable
fun FilesScreen(vm: RemoteViewModel, onClose: () -> Unit) {
    val files = vm.files
    val state by files.state.collectAsStateWithLifecycle()
    val storage = remember { vm.phoneStorage }
    DisposableEffect(files) {
        files.open()
        onDispose { files.leave() }
    }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.sendFiles(it) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { if (it != null) vm.sendFolder(it) }
    var saving by remember { mutableStateOf<RemoteFile?>(null) }
    val choosePlace = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val file = saving
        if (uri != null && file != null) files.fetch(file, storage.at(uri))
        saving = null
    }
    FilesContent(
        state, files, onClose,
        onSendFiles = { pick.launch(arrayOf("*/*")) },
        onSendFolder = { pickFolder.launch(null) },
        onFetch = {
            if (it.isFolder) { if (SAVES_FOLDERS) files.fetch(it, storage.folderInDownloads(it.name)) }
            else if (Build.VERSION.SDK_INT >= 29) files.fetch(it, storage.inDownloads(it.name))
            else { saving = it; choosePlace.launch(safeFileName(it.name)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesContent(
    state: FilesState,
    files: RemoteFiles,
    onClose: () -> Unit,
    onSendFiles: () -> Unit,
    onSendFolder: () -> Unit,
    onFetch: (RemoteFile) -> Unit,
) {
    val up = state.paths.parent(state.path).takeIf { state.connected }
    BackHandler { if (up != null) files.list(up) else onClose() }
    val onDrives = state.paths.windows && state.path == state.paths.top

    // The transfers are at the top of the list, so further down the user would see nothing happen.
    val list = rememberLazyListState()
    val messages = remember { SnackbarHostState() }
    val transfers by rememberUpdatedState(state.transfers)
    LaunchedEffect(Unit) {
        var seen = transfers
        snapshotFlow { transfers }
            .mapNotNull { now -> transferNews(seen, now).also { seen = now } }
            .collectLatest {
                val answer = messages.showSnackbar(it, actionLabel = "Show", duration = SnackbarDuration.Short)
                if (answer == SnackbarResult.ActionPerformed) list.animateScrollToItem(0)
            }
    }

    var folder by remember { mutableStateOf<RemoteFile?>(null) }
    folder?.let {
        AlertDialog(
            onDismissRequest = { folder = null },
            title = { Text("Save this folder?") },
            text = { Text("Everything in ${it.name} is copied to this phone, except hidden files.") },
            confirmButton = { TextButton(onClick = { folder = null; onFetch(it) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { folder = null }) { Text("Cancel") } },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(messages) },
        topBar = {
            TopAppBar(
                expandedHeight = twoLineBarHeight(),
                title = {
                    Column {
                        Text(
                            if (state.path.isEmpty()) "Files" else state.paths.title(state.path),
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (state.path.isNotEmpty() && !onDrives) Text(
                            state.path, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the PC's screen") }
                },
                actions = {
                    IconButton(onClick = { up?.let(files::list) }, enabled = up != null) {
                        Icon(Icons.Filled.ArrowUpward, "Folder above")
                    }
                },
            )
        },
        floatingActionButton = {
            if (state.connected && state.path.isNotEmpty() && !onDrives) Box {
                var choosing by remember { mutableStateOf(false) }
                ExtendedFloatingActionButton(
                    text = { Text("Send files here") }, icon = { Icon(Icons.Filled.Upload, "Send files here") },
                    onClick = { choosing = true },
                )
                DropdownMenu(choosing, onDismissRequest = { choosing = false }) {
                    DropdownMenuItem(
                        text = { Text("Choose files") }, onClick = { choosing = false; onSendFiles() },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null) },
                    )
                    DropdownMenuItem(
                        text = { Text("Choose a folder") }, onClick = { choosing = false; onSendFolder() },
                        leadingIcon = { Icon(Icons.Filled.Folder, null) },
                    )
                }
            }
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            // Keeps its place, so the list doesn't jump when loading starts and ends.
            Box(Modifier.fillMaxWidth().height(4.dp)) { if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth()) }
            LaunchedEffect(state.path) { list.scrollToItem(0) }
            LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 96.dp)) {
                if (state.error.isNotEmpty()) item {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                        if (!state.connected) TextButton(onClick = files::open) { Text("Try again") }
                    }
                }
                if (state.transfers.isNotEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Transfers", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            if (state.transfers.any { !it.unfinished }) TextButton(onClick = files::clearFinished) { Text("Clear") }
                        }
                    }
                    items(state.transfers, key = { "t${it.id}" }) { TransferRow(it, state.connected, files) }
                    item { HorizontalDivider(Modifier.padding(vertical = 8.dp)) }
                }
                if (state.connected && !state.loading && state.error.isEmpty() && state.files.isEmpty()) item {
                    Text(
                        "This folder is empty", Modifier.padding(16.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(state.files) { file ->
                    FileRow(
                        file, onDrives, enabled = state.connected,
                        onOpen = { files.list(state.paths.child(state.path, file.name)) },
                        onFetch = { if (file.isFolder) folder = file else onFetch(file) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FileRow(file: RemoteFile, drive: Boolean, enabled: Boolean, onOpen: () -> Unit, onFetch: () -> Unit) {
    val context = LocalContext.current
    ListItem(
        modifier = if (file.isFolder) Modifier.clickable(enabled = enabled, onClick = onOpen) else Modifier,
        leadingContent = {
            Icon(
                when {
                    drive -> Icons.Filled.Storage
                    file.isFolder -> Icons.Filled.Folder
                    else -> Icons.AutoMirrored.Filled.InsertDriveFile
                },
                contentDescription = if (file.isFolder) "Folder" else "File",
                tint = if (file.isFolder) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = { FileName(file.name, maxLines = 2) },
        supportingContent = if (file.isFolder) null else {
            {
                val date = if (file.modified <= 0) "" else " · " + DateUtils.formatDateTime(
                    context, file.modified * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_ABBREV_MONTH,
                )
                Text(Formatter.formatShortFileSize(context, file.size) + date)
            }
        },
        trailingContent = if (drive || file.isFolder && !SAVES_FOLDERS) null else {
            { IconButton(onClick = onFetch, enabled = enabled) { Icon(Icons.Filled.Download, "Save ${file.name} on this phone") } }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TransferRow(t: Transfer, connected: Boolean, files: RemoteFiles) {
    val context = LocalContext.current
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    val progress = (if (t.total > 0) "${size(t.done)} of ${size(t.total)}" else size(t.done)) +
        if (t.files > 0) " · ${t.filesDone} of ${t.files} files" else ""
    ListItem(
        leadingContent = {
            Icon(if (t.toPc) Icons.Filled.Upload else Icons.Filled.Download, if (t.toPc) "To the PC" else "To this phone")
        },
        headlineContent = { FileName(t.name, maxLines = 1) },
        supportingContent = {
            Column {
                Text(
                    when (t.state) {
                        TransferState.WAITING -> "Waiting"
                        TransferState.RUNNING -> progress
                        TransferState.STOPPED -> "Interrupted" + if (t.done > 0) " after $progress" else ""
                        TransferState.ASKING -> if (t.files > 0) "The PC already has some of these files. Replace them?"
                            else "The PC already has a file with this name. Replace it?"
                        TransferState.DONE -> t.note.ifEmpty {
                            when {
                                t.toPc -> "Sent to the PC"
                                Build.VERSION.SDK_INT >= 29 -> "Saved in Downloads, folder ${PhoneStorage.FOLDER}"
                                else -> "Saved on this phone"
                            }
                        }
                        TransferState.FAILED -> "Failed: ${t.note}"
                        TransferState.CANCELLED -> "Cancelled"
                    },
                    color = if (t.state == TransferState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (t.state == TransferState.RUNNING) {
                    val bar = Modifier.fillMaxWidth().padding(top = 6.dp)
                    if (t.total > 0) LinearProgressIndicator({ (t.done.toFloat() / t.total).coerceIn(0f, 1f) }, bar)
                    else LinearProgressIndicator(bar)
                }
                if (t.state == TransferState.STOPPED) {
                    TextButton(onClick = { files.resume(t.id) }, enabled = connected) { Text("Continue") }
                }
                if (t.state == TransferState.ASKING) FlowRow {
                    TextButton(onClick = { files.answer(t.id, true) }) { Text("Replace") }
                    TextButton(onClick = { files.answer(t.id, false) }) { Text(if (t.files > 0) "Keep the PC's files" else "Keep the PC's file") }
                }
            }
        },
        trailingContent = if (!t.unfinished) null else {
            { IconButton(onClick = { files.cancel(t.id) }) { Icon(Icons.Filled.Close, "Cancel ${t.name}") } }
        },
    )
}
