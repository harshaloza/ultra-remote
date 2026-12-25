package net.ultraremote.app.ui.connect

import android.os.Build
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import net.ultraremote.app.ui.theme.mainButton
import net.ultraremote.app.R
import net.ultraremote.app.data.matching
import net.ultraremote.app.domain.model.RecentConnection
import net.ultraremote.app.lock.LockedPassword
import net.ultraremote.app.lock.askFingerprint
import net.ultraremote.app.update.AppUpdater
import net.ultraremote.app.update.UpdateState
import net.ultraremote.app.connection.ConnectionManager
import net.ultraremote.app.connection.SetupCode
import net.ultraremote.app.wake.WakeAddress

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConnectScreen(
    onConnect: (partnerId: String) -> Unit,
    onOpenSettings: () -> Unit,
    vm: ConnectViewModel = viewModel(),
    scanner: @Composable (onCode: (SetupCode) -> Unit, onClose: () -> Unit) -> Unit = { onCode, onClose -> ScanScreen(onCode, onClose) },
    /** The PC whose home screen icon was tapped. */
    tapped: String? = null,
    onTappedDone: () -> Unit = {},
) {
    val partnerId by vm.partnerId.collectAsStateWithLifecycle()
    val password by vm.password.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    /** Null while not searching. */
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember(recent, query) { recent.matching(query.orEmpty()) }
    BackHandler(enabled = query != null) { query = null }
    val passwordFocus = remember { FocusRequester() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // The phone keyboard would cover what is found, so the search field moves to the top.
    val searching = query != null
    val typing = WindowInsets.isImeVisible
    LaunchedEffect(searching, typing) { if (searching) list.animateScrollToItem(1) }

    // A session just ended may have taught us the PC's name.
    LifecycleResumeEffect(vm) {
        vm.reload()
        onPauseOrDispose { }
    }

    val update by AppUpdater.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm) {
        vm.notices.collect {
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(it, duration = SnackbarDuration.Long) }
        }
    }

    val locked by vm.locked.collectAsStateWithLifecycle()
    val canLock by vm.canLock.collectAsStateWithLifecycle()
    var save by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current

    fun open(id: String, password: String, toSave: String? = null, wasSaved: Boolean = false, scanned: Boolean = false) {
        vm.remember(id)
        vm.offer(id, password, toSave, wasSaved, scanned)
        vm.onPasswordChange("") // one-time passwords change after every session
        save = false
        onConnect(id)
    }

    fun typePassword(pc: String) {
        vm.onPartnerIdChange(pc)
        query = null
        scope.launch {
            list.scrollToItem(0)
            passwordFocus.requestFocus()
        }
    }

    /** Reads the saved password with the user's fingerprint, and connects. */
    fun unlock(id: String) {
        if (Build.VERSION.SDK_INT < 30) return typePassword(id)
        val cipher = vm.vault.unlockingCipher(id)
        if (cipher == null) {
            vm.reload()
            vm.tell("The saved password can't be used any more, for example because a fingerprint was added to this phone. Type it again.")
            return typePassword(id)
        }
        keyboard?.hide()
        val name = recent.firstOrNull { it.partnerId == id }?.alias.orEmpty().ifBlank { groupedId(id) }
        askFingerprint(
            context, "Connect to $name", "Unlocks the saved password", "Type password", cipher,
            onOther = { typePassword(id) }, onProblem = vm::tell,
        ) { ready ->
            val saved = runCatching { LockedPassword.open(ready, id, vm.vault.sealed(id).orEmpty()) }.getOrNull()
            if (saved != null) open(id, saved, wasSaved = true)
            else {
                vm.forgetPassword(id)
                vm.tell("The saved password can't be read any more. Type it again.")
                typePassword(id)
            }
        }
    }

    fun noServer(): Boolean {
        if (ConnectionManager.serverSet) return false
        vm.tell("Add your server first.")
        onOpenSettings()
        return true
    }

    fun pick(id: String) {
        if (noServer()) return
        if (vm.canLock.value && id in vm.locked.value) unlock(id) else typePassword(id)
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(tapped) {
        val id = tapped ?: return@LaunchedEffect
        lifecycle.withResumed {} // Android refuses the fingerprint question before that
        vm.reload()
        if (vm.recent.value.any { it.partnerId == id }) pick(id) else vm.tell("That PC is no longer in your list.")
        onTappedDone()
    }

    fun connect() {
        val id = partnerId
        val typed = password
        when {
            !vm.canConnect || noServer() -> return
            typed.isEmpty() && canLock && id in locked -> unlock(id)
            save && canLock && typed.isNotEmpty() && Build.VERSION.SDK_INT >= 30 -> {
                keyboard?.hide()
                val cipher = runCatching { vm.vault.lockingCipher() }.getOrNull()
                    ?: return vm.tell("This phone can't lock the password. Connect without saving it.")
                askFingerprint(
                    context, "Save the password", "It is locked with your fingerprint", "Cancel", cipher, onProblem = vm::tell,
                ) { ready ->
                    val sealed = runCatching { LockedPassword.seal(ready, id, typed) }.getOrNull()
                    if (sealed != null) open(id, typed, toSave = sealed)
                    else vm.tell("This phone can't lock the password. Connect without saving it.")
                }
            }
            else -> open(id, typed)
        }
    }

    var scanning by rememberSaveable { mutableStateOf(false) }
    var scanned by remember { mutableStateOf<SetupCode?>(null) }
    /** A scanned code that names another server than the one in use. */
    var otherServer by remember { mutableStateOf<SetupCode?>(null) }

    fun use(code: SetupCode) {
        // A saved password only goes by itself to a PC on the server it was used with.
        val sameServer = ConnectionManager.serverSet && !vm.needsQuestion(code)
        vm.useServer(code)
        if (code.pass.isNotEmpty()) {
            vm.onPartnerIdChange(code.partnerId)
            open(code.partnerId, code.pass, scanned = true)
        } else if (sameServer && vm.canLock.value && code.partnerId in vm.locked.value) {
            vm.onPartnerIdChange(code.partnerId)
            unlock(code.partnerId)
        } else {
            vm.tell("Ready. Now type the password shown on the PC.")
            typePassword(code.partnerId)
        }
    }

    if (scanning) {
        scanner({ scanned = it; scanning = false }, { scanning = false })
        return
    }
    LaunchedEffect(scanned) {
        val code = scanned ?: return@LaunchedEffect
        withFrameNanos {} // the password field has to be on the screen again before it can get the cursor
        if (vm.needsQuestion(code)) otherServer = code else use(code)
        scanned = null
    }
    otherServer?.let { code ->
        AlertDialog(
            onDismissRequest = { otherServer = null },
            title = { Text("Use another server?") },
            text = {
                Text(
                    "This code belongs to the server ${code.host}. The phone now uses ${ConnectionManager.rendezvousHost}.\n\n" +
                        "Only change it if the code is from your own PC. PCs on the other server can't be reached after that.",
                )
            },
            confirmButton = { TextButton(onClick = { otherServer = null; use(code) }) { Text("Use it") } },
            dismissButton = { TextButton(onClick = { otherServer = null }) { Text("Cancel") } },
        )
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item {
                Row(Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_session), contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp),
                    )
                    Text(
                        "Ultra Remote",
                        style = MaterialTheme.typography.headlineMedium,
                        modifier = Modifier.weight(1f).padding(start = 12.dp),
                    )
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings") }
                }
                Spacer(Modifier.height(20.dp))
                if (update is UpdateState.Ready || update is UpdateState.Loading || update is UpdateState.Installing) {
                    UpdateCard(update, { AppUpdater.install(context) }, Modifier.widthIn(max = MAX_WIDTH))
                    Spacer(Modifier.height(20.dp))
                }
                if (!ConnectionManager.serverSet) {
                    NoServerCard({ scanning = true }, onOpenSettings, Modifier.widthIn(max = MAX_WIDTH))
                    Spacer(Modifier.height(20.dp))
                }
                ConnectForm(partnerId, password, passwordFocus, vm, canLock, canLock && partnerId in locked, save, { save = it }, { scanning = true }, ::connect)
                Spacer(Modifier.height(28.dp))
            }
            item {
                PcsHeading(query, searchable = recent.size > 1, onQuery = { query = it })
                Spacer(Modifier.height(8.dp))
                if (recent.isEmpty()) {
                    Text(
                        "PCs you connect to are kept here, so next time you only need the password.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth(),
                    )
                } else if (shown.isEmpty()) {
                    Text(
                        "No PC with that name or ID.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth(),
                    )
                }
            }
            items(shown, key = { it.partnerId }) { pc ->
                PcRow(
                    pc,
                    fingerprint = canLock && pc.partnerId in locked,
                    Modifier.animateItem().padding(bottom = 8.dp),
                    onPick = { pick(pc.partnerId) },
                    onAddToHome = if (vm.canAddToHome) ({ vm.addToHome(pc) }) else null,
                    onForgetPassword = { vm.forgetPassword(pc.partnerId) },
                    onFavourite = { vm.setFavourite(pc.partnerId, !pc.favourite) },
                    onRename = { vm.rename(pc.partnerId, it) },
                    onRemove = {
                        val undo = vm.forget(pc)
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            val name = pc.alias.ifBlank { groupedId(pc.partnerId) }
                            if (snackbar.showSnackbar("Removed $name", "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) undo()
                        }
                    },
                    onWake = { vm.wake(pc) },
                    onWakeAddress = { vm.setWakeAddress(pc.partnerId, it) },
                    findWakeAddress = { vm.findWakeAddress(pc.partnerId) },
                )
            }
        }
    }
}

@Composable
private fun NoServerCard(onScan: () -> Unit, onOpenSettings: () -> Unit, modifier: Modifier) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(20.dp)) {
            Text("Add your server", style = MaterialTheme.typography.titleMedium)
            Text(
                "This phone and your PC find each other through it. The PC shows a code with everything in it: click the code symbol beside its ID.",
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(colors = mainButton(), onClick = onScan, shape = MaterialTheme.shapes.medium) { Text("Scan the code") }
                TextButton(onClick = onOpenSettings, shape = MaterialTheme.shapes.medium) { Text("Type it instead") }
            }
        }
    }
}

/** The heading of the list, or the search field in its place. */
@Composable
private fun PcsHeading(query: String?, searchable: Boolean, onQuery: (String?) -> Unit) {
    val row = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth()
    if (query == null) {
        Row(row.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Your PCs", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (searchable) IconButton(onClick = { onQuery("") }) { Icon(Icons.Filled.Search, "Search your PCs") }
        }
    } else {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text("Name or ID") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = { IconButton(onClick = { onQuery(null) }) { Icon(Icons.Filled.Close, "Stop searching") } },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            modifier = row.focusRequester(focus),
        )
    }
}

@Composable
private fun ConnectForm(
    partnerId: String,
    password: String,
    passwordFocus: FocusRequester,
    vm: ConnectViewModel,
    canSave: Boolean,
    saved: Boolean,
    save: Boolean,
    onSave: (Boolean) -> Unit,
    onScan: () -> Unit,
    connect: () -> Unit,
) {
    var visible by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.widthIn(max = MAX_WIDTH).fillMaxWidth(),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Connect to a PC", style = MaterialTheme.typography.titleLarge)
            Text(
                "Enter the ID and password shown in Ultra Remote on the PC.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = partnerId,
                onValueChange = vm::onPartnerIdChange,
                label = { Text("PC's ID") },
                singleLine = true,
                trailingIcon = { IconButton(onClick = onScan) { Icon(Icons.Filled.QrCodeScanner, contentDescription = "Scan the PC's code") } },
                shape = MaterialTheme.shapes.medium,
                // Not digits only: the PC program lets people choose an ID with letters.
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = password,
                onValueChange = vm::onPasswordChange,
                label = { Text("Password") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(
                            if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = if (visible) "Hide password" else "Show password",
                        )
                    }
                },
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { connect() }),
                modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus),
            )
            if (canSave && password.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(save, role = Role.Checkbox, onValueChange = onSave),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(save, onCheckedChange = null, Modifier.padding(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Save, locked with my fingerprint", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "For a password that stays the same. A one-time password changes.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            } else Spacer(Modifier.height(20.dp))
            Button(
                colors = mainButton(), onClick = connect,
                enabled = partnerId.isNotBlank(),
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                val unlock = saved && password.isEmpty()
                if (unlock) Icon(Icons.Filled.Fingerprint, contentDescription = null, Modifier.padding(end = 8.dp))
                Text(if (unlock) "Connect with fingerprint" else "Connect", style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

@Composable
private fun PcRow(
    pc: RecentConnection,
    /** Its password is saved, so a tap asks for the fingerprint. */
    fingerprint: Boolean,
    modifier: Modifier,
    onPick: () -> Unit,
    /** Null when the home screen takes no shortcuts. */
    onAddToHome: (() -> Unit)?,
    onForgetPassword: () -> Unit,
    onFavourite: () -> Unit,
    onRename: (String) -> Unit,
    onRemove: () -> Unit,
    onWake: () -> Unit,
    onWakeAddress: (String) -> Unit,
    findWakeAddress: suspend () -> String?,
) {
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var settingWake by rememberSaveable { mutableStateOf(false) }
    val id = groupedId(pc.partnerId)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.widthIn(max = MAX_WIDTH).fillMaxWidth(),
    ) {
        Row(Modifier.clickable(onClick = onPick).padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (fingerprint) Icons.Filled.Fingerprint else Icons.Filled.Computer,
                    contentDescription = if (fingerprint) "Connects with your fingerprint" else null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(
                    pc.alias.ifBlank { id },
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val used = remember(pc.lastConnectedEpochMs) {
                    val now = System.currentTimeMillis()
                    if (now - pc.lastConnectedEpochMs < DateUtils.MINUTE_IN_MILLIS) "Just now"
                    else DateUtils.getRelativeTimeSpanString(pc.lastConnectedEpochMs, now, DateUtils.MINUTE_IN_MILLIS)
                }
                Text(
                    if (pc.alias.isBlank()) "$used" else "$id  ·  $used",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            val name = pc.alias.ifBlank { id }
            IconButton(onClick = onFavourite) {
                if (pc.favourite) Icon(Icons.Filled.Star, "Remove $name from favourites", tint = MaterialTheme.colorScheme.primary)
                else Icon(Icons.Outlined.StarBorder, "Add $name to favourites", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Options for $name") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (onAddToHome != null) DropdownMenuItem(text = { Text("Add to home screen") }, onClick = { menu = false; onAddToHome() })
                    if (pc.wakeAddress.isBlank()) {
                        DropdownMenuItem(text = { Text("Set up waking") }, onClick = { menu = false; settingWake = true })
                    } else {
                        DropdownMenuItem(text = { Text("Wake up") }, onClick = { menu = false; onWake() })
                        DropdownMenuItem(text = { Text("Change wake address") }, onClick = { menu = false; settingWake = true })
                    }
                    if (fingerprint) DropdownMenuItem(text = { Text("Forget password") }, onClick = { menu = false; onForgetPassword() })
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; renaming = true })
                    DropdownMenuItem(text = { Text("Remove from list") }, onClick = { menu = false; onRemove() })
                }
            }
        }
    }
    if (settingWake) WakeDialog(pc.wakeAddress, findWakeAddress, onSave = { settingWake = false; onWakeAddress(it) }) { settingWake = false }
    if (renaming) {
        var name by remember { mutableStateOf(pc.alias) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename PC") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = false; onRename(name.trim()) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun WakeDialog(saved: String, find: suspend () -> String?, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(saved) }
    var looking by remember { mutableStateOf(saved.isBlank()) }
    val address = WakeAddress.parse(text)
    LaunchedEffect(Unit) {
        if (looking) {
            val found = find()
            if (text.isBlank() && found != null) text = found // what the user typed meanwhile stays
            looking = false
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wake this PC") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("The PC has to be plugged in to power, connected to the router by cable, and this phone on the same network.")
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    text, { text = it },
                    label = { Text("Physical address (MAC)") },
                    placeholder = { Text("00:00:00:00:00:00") },
                    supportingText = {
                        Text(
                            if (looking) "Asking the PC for it…"
                            else if (text.isNotBlank() && address == null) "12 characters, 0 to 9 and A to F"
                            else "On the PC: Settings, Network & internet, Ethernet"
                        )
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii,
                    ),
                )
            }
        },
        confirmButton = {
            // Saving an empty field turns waking off again.
            TextButton(onClick = { onSave(address.orEmpty()) }, enabled = address != null || (text.isBlank() && saved.isNotBlank())) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** 246813579 as "246 813 579", the way the PC program shows it on the PC. */
fun groupedId(id: String): String =
    if (id.length < 4 || !id.all { it in '0'..'9' }) id
    else id.reversed().chunked(3).joinToString(" ").reversed()

private val MAX_WIDTH = 520.dp
