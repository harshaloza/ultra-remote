package net.ultraremote.app.ui.remote

import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.ultraremote.app.ui.theme.mainButton
import net.ultraremote.app.ui.twoLineBarHeight
import net.ultraremote.app.input.KeyboardController
import net.ultraremote.app.terminal.CommandLine
import net.ultraremote.app.terminal.CommandLine.Phase
import net.ultraremote.app.terminal.Line
import net.ultraremote.app.terminal.Look
import net.ultraremote.app.terminal.Terminal

/** A Windows command line on the PC. Going back leaves it running; it is ended from its menu. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CommandLineScreen(
    pc: String,
    commands: CommandLine,
    keyboard: KeyboardController,
    connected: Boolean,
    onClose: () -> Unit,
) {
    val state by commands.state.collectAsStateWithLifecycle()
    val terminal by commands.terminal.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var textSize by rememberSaveable { mutableIntStateOf(NORMAL_TEXT) }
    var typing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    /** What was on screen when the user began to choose text; it must not move under their finger. */
    var frozen by remember { mutableStateOf<String?>(null) }
    var toPaste by remember { mutableStateOf<String?>(null) }
    val open = state.phase == Phase.OPEN
    LaunchedEffect(open) { typing = open }

    // Closing the phone keyboard with Back must be noticed, or a tap couldn't open it again.
    val imeVisible = WindowInsets.isImeVisible
    var imeWasVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeWasVisible && !imeVisible) typing = false
        imeWasVisible = imeVisible
    }
    BackHandler { if (frozen != null) frozen = null else onClose() }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            // Sideways, the phone keyboard leaves room for only a few rows.
            if (!(landscape && imeVisible)) TopAppBar(
                windowInsets = WindowInsets(0),
                expandedHeight = twoLineBarHeight(),
                title = {
                    Column {
                        Text(if (frozen != null) "Select text" else "Command line", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (pc.isNotBlank()) Text(
                            pc, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = { if (frozen != null) frozen = null else onClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, if (frozen != null) "Back to the command line" else "Back to the PC's screen")
                    }
                },
                actions = {
                    val chosen = frozen
                    if (chosen != null) TextButton(onClick = { clipboard.setText(AnnotatedString(chosen)); frozen = null }) { Text("Copy all") }
                    else {
                        IconButton(onClick = { typing = false; frozen = terminal.text(COPY_ROWS) }) { Icon(Icons.Filled.ContentCopy, "Select text to copy") }
                        IconButton(enabled = open, onClick = {
                            val text = clipboard.getText()?.text.orEmpty()
                            // Every line end runs a command.
                            if (text.trimEnd().any { it == '\n' || it == '\r' }) toPaste = text else if (text.isNotEmpty()) commands.paste(text.trimEnd('\n', '\r'))
                        }) { Icon(Icons.Filled.ContentPaste, "Paste") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem({ Text("Larger text") }, enabled = textSize < MAX_TEXT, onClick = { textSize += TEXT_STEP })
                                DropdownMenuItem({ Text("Smaller text") }, enabled = textSize > MIN_TEXT, onClick = { textSize -= TEXT_STEP })
                                DropdownMenuItem(
                                    { Text("End the command line", color = MaterialTheme.colorScheme.error) },
                                    onClick = { menu = false; commands.close(); onClose() },
                                )
                            }
                        }
                    }
                },
            )
            val shown = frozen
            if (shown != null) {
                val scroll = rememberScrollState(Int.MAX_VALUE) // the newest text is at the end
                SelectionContainer(Modifier.weight(1f).fillMaxWidth().background(BACKGROUND)) {
                    Text(
                        shown, Modifier.fillMaxSize().verticalScroll(scroll).padding(4.dp),
                        color = PLAIN, fontFamily = FontFamily.Monospace, fontSize = textSize.sp, lineHeight = (textSize * 1.25f).sp,
                    )
                }
                return@Column
            }
            Box(Modifier.weight(1f).fillMaxWidth().background(BACKGROUND)) {
                TerminalView(commands, terminal, state.phase, textSize, start = connected, onTap = { if (open) typing = true })
                if (state.phase == Phase.OPENING) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            if (state.phase == Phase.ENDED) Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(state.message, textAlign = TextAlign.Center)
                if (connected) Button(
                    colors = mainButton(), onClick = { commands.open(terminal.columns, terminal.rows) }, modifier = Modifier.padding(top = 12.dp),
                ) { Text("Start a new one") }
            } else if (open) Row(verticalAlignment = Alignment.CenterVertically) {
                SpecialKeys(keyboard, Modifier.weight(1f).height(48.dp), commandLine = true)
                IconButton(onClick = { typing = !typing }) { Icon(Icons.Filled.Keyboard, if (typing) "Close the keyboard" else "Open the keyboard") }
            }
        }
        // In a Box, because Surface would stretch it over everything, and it would take every tap.
        if (open) Box { KeyboardCapture(typing, keyboard) }
    }

    toPaste?.let { text ->
        val lines = text.trimEnd().lines().size
        AlertDialog(
            onDismissRequest = { toPaste = null },
            title = { Text("Paste $lines lines?") },
            text = { Text("The PC may run each line as a command right away.\n\n${text.trim().take(200)}${if (text.trim().length > 200) "…" else ""}") },
            confirmButton = { TextButton(onClick = { commands.paste(text); toPaste = null }) { Text("Paste") } },
            dismissButton = { TextButton(onClick = { toPaste = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TerminalView(commands: CommandLine, terminal: Terminal, phase: Phase, textSize: Int, start: Boolean, onTap: () -> Unit) {
    val changes by commands.changes.collectAsStateWithLifecycle()
    val typed by commands.typed.collectAsStateWithLifecycle()
    val density = LocalDensity.current
    val ink = remember(textSize, density) { Ink(with(density) { textSize.sp.toPx() }) }
    val cursorColour = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 4.dp).clipToBounds()) {
        val columns = (constraints.maxWidth / ink.width).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        val fit = (constraints.maxHeight / ink.height).toInt().coerceIn(MIN_ROWS, MAX_ROWS)
        LaunchedEffect(columns, fit, phase, start) {
            // The keyboard slides in and out: only the size it ends with counts.
            delay(RESIZE_PAUSE_MS)
            if (phase == Phase.NONE && start) commands.open(columns, fit) else commands.resize(columns, fit)
        }

        /** How far the user scrolled up, in pixels. */
        var back by remember(terminal) { mutableFloatStateOf(0f) }
        var scrolledOff by remember(terminal) { mutableLongStateOf(terminal.scrolledOff) }
        val scroll = rememberScrollableState { by ->
            val before = back
            back = (back + by).coerceIn(0f, terminal.historySize * ink.height)
            back - before
        }
        LaunchedEffect(terminal, changes) {
            // Someone reading further back isn't pulled away by new output.
            val new = terminal.scrolledOff - scrolledOff
            scrolledOff += new
            if (back > 0) back = (back + new * ink.height).coerceIn(0f, terminal.historySize * ink.height)
        }
        LaunchedEffect(typed) { back = 0f }

        Canvas(
            Modifier.fillMaxSize().scrollable(scroll, Orientation.Vertical)
                .pointerInput(onTap) { detectTapGestures { onTap() } }
                .semantics { contentDescription = "Command line" }
        ) {
            @Suppress("UNUSED_EXPRESSION") changes // draw again when it changes
            val rowsBack = kotlin.math.ceil(back / ink.height).toInt()
            val view = terminal.view(fit + 1, rowsBack)
            val shift = back - rowsBack * ink.height
            view.lines.forEachIndexed { i, line -> row(ink, line, i * ink.height + shift, if (i == view.cursorRow) view.cursorColumn else -1, cursorColour) }
        }
    }
}

/** The font, and how much room one character takes. */
private class Ink(size: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.MONOSPACE; textSize = size }
    val width = paint.measureText("M")
    val height = kotlin.math.ceil(paint.fontMetrics.run { descent - ascent })
    val baseline = -paint.fontMetrics.ascent
}

private fun DrawScope.row(ink: Ink, line: Line, y: Float, cursor: Int, cursorColour: Color) {
    val text = StringBuilder()
    var i = 0
    while (i < line.columns) {
        val look = line.looks[i]
        val from = i
        text.setLength(0)
        // Plain letters of one look are drawn together. Others may be wider or narrower in the font, so each starts at its place.
        do {
            val c = line.chars[i]
            if (c != Line.RIGHT_HALF) { if (c == 0) text.append(' ') else text.appendCodePoint(c); line.marks?.get(i)?.let(text::append) }
            i++
        } while (i < line.columns && i != cursor && i - 1 != cursor && line.looks[i] == look && together(line, i))
        if (i < line.columns && line.chars[i] == Line.RIGHT_HALF) i++

        val swapped = (look and Look.INVERSE != 0L)
        var front = colour(Look.text(look), if (look and Look.BOLD != 0L) BRIGHTER else 0) ?: PLAIN
        var behind = colour(Look.back(look), 0)
        if (swapped) { val b = behind ?: BACKGROUND; behind = front; front = b }
        if (cursor in from until i) { behind = cursorColour; front = BACKGROUND }
        val x = from * ink.width
        // A little wider, so that no gap shows between two of them.
        if (behind != null) drawRect(behind, Offset(x, y), Size((i - from) * ink.width + 0.5f, ink.height))
        if (look and Look.HIDDEN != 0L || text.isBlank() && look and (Look.UNDERLINE or Look.STRIKE) == 0L) continue
        ink.paint.color = front.copy(alpha = if (look and Look.DIM != 0L) 0.6f else 1f).toArgb()
        ink.paint.isFakeBoldText = look and Look.BOLD != 0L
        ink.paint.textSkewX = if (look and Look.ITALIC != 0L) -0.2f else 0f
        ink.paint.isUnderlineText = look and Look.UNDERLINE != 0L
        ink.paint.isStrikeThruText = look and Look.STRIKE != 0L
        drawIntoCanvas { it.nativeCanvas.drawText(text.toString(), x, y + ink.baseline, ink.paint) }
    }
}

private fun together(line: Line, i: Int) =
    simple(line, i) && simple(line, i - 1) || line.chars[i] in INDIAN_SCRIPTS && line.chars[i - 1] in INDIAN_SCRIPTS

private fun simple(line: Line, i: Int) = line.chars[i] in 0..0x7E && line.marks?.get(i) == null

private fun colour(packed: Int, brighter: Int): Color? = when {
    packed == 0 -> null
    Look.isRgb(packed) -> Color(packed and 0xFFFFFF or (0xFF shl 24))
    else -> numbered((packed - 1).let { if (it < 8) it + brighter else it })
}

private fun numbered(n: Int): Color = when {
    n < 16 -> COLOURS[n]
    n < 232 -> (n - 16).let { Color(step(it / 36), step(it / 6 % 6), step(it % 6)) }
    else -> (8 + (n - 232) * 10).let { Color(it, it, it) }
}

private fun step(n: Int) = if (n == 0) 0 else 55 + n * 40

private val BACKGROUND = Color(0xFF121317)
private val PLAIN = Color(0xFFDADCE2)
/** Black, red, green, yellow, blue, magenta, cyan and white, then the same brighter. Blue is lighter than usual, to be readable. */
private val COLOURS = listOf(
    0xFF1D2523, 0xFFE0564A, 0xFF4DB36A, 0xFFCFA63A, 0xFF5A8DEE, 0xFFB878D8, 0xFF46B3BE, 0xFFC5CECB,
    0xFF76837F, 0xFFFF8478, 0xFF7EDB95, 0xFFF2D06B, 0xFF8FB4FF, 0xFFDBA3F5, 0xFF7ADDE6, 0xFFF4F8F7,
).map { Color(it) }
private const val BRIGHTER = 8
/** Their letters change shape beside each other. */
private val INDIAN_SCRIPTS = 0x900..0xDFF

private const val NORMAL_TEXT = 13
private const val MIN_TEXT = 7
private const val MAX_TEXT = 25
private const val TEXT_STEP = 2
private const val MIN_COLUMNS = 20
private const val MAX_COLUMNS = 300
private const val MIN_ROWS = 3
private const val MAX_ROWS = 150
private const val RESIZE_PAUSE_MS = 150L
private const val COPY_ROWS = 500
