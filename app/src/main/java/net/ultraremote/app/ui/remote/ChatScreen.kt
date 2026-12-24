package net.ultraremote.app.ui.remote

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.ultraremote.app.chat.Chat
import net.ultraremote.app.chat.ChatLine
import net.ultraremote.app.ui.twoLineBarHeight
import java.util.Date

/** Messages to and from whoever sits at the PC. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    pc: String,
    lines: List<ChatLine>,
    connected: Boolean,
    draft: String,
    onDraft: (String) -> Unit,
    onSend: (String) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    // Newest first, because the list is laid out from the bottom.
    val list = rememberLazyListState()
    val newest = lines.lastOrNull()
    LaunchedEffect(newest?.id) {
        // Someone reading further back isn't pulled away by a message from the PC.
        if (newest != null && (!newest.fromPc || list.firstVisibleItemIndex <= 1)) list.animateScrollToItem(0)
    }
    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                expandedHeight = twoLineBarHeight(),
                title = {
                    Column {
                        Text("Chat")
                        if (pc.isNotBlank()) Text(
                            pc, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to the PC's screen") }
                },
            )
        },
    ) { room ->
        Column(Modifier.padding(room).fillMaxSize()) {
            if (lines.isEmpty()) Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Write to the person at the PC. Your message opens in a small window on its screen, where they can answer.",
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else LazyColumn(
                Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = true,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(lines.asReversed(), key = { it.id }) { Bubble(it) }
            }
            if (connected) {
                val send = { if (draft.isNotBlank()) { onSend(draft); onDraft("") } }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        draft, { onDraft(it.take(Chat.MAX_LENGTH)) }, Modifier.weight(1f),
                        placeholder = { Text("Message") }, maxLines = 4,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    FilledIconButton(send, Modifier.padding(start = 8.dp, bottom = 4.dp).size(48.dp), enabled = draft.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.Send, "Send")
                    }
                }
            } else Text(
                "The session has ended.",
                Modifier.fillMaxWidth().padding(16.dp),
                textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Bubble(line: ChatLine) {
    val context = LocalContext.current
    val time = remember(line.timeMs) { DateFormat.getTimeFormat(context).format(Date(line.timeMs)) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (line.fromPc) Alignment.Start else Alignment.End) {
        Surface(
            Modifier.padding(start = if (line.fromPc) 0.dp else 48.dp, end = if (line.fromPc) 48.dp else 0.dp).widthIn(max = 480.dp),
            shape = MaterialTheme.shapes.medium,
            color = if (line.fromPc) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.primaryContainer,
        ) {
            SelectionContainer { Text(line.text, Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) }
        }
        Text(
            if (line.failed) "Not sent" else "${if (line.fromPc) "PC" else "You"}, $time",
            style = MaterialTheme.typography.bodySmall,
            color = if (line.failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
