package net.ultraremote.app.protocol.rustdesk

import com.google.protobuf.ByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.proto.CloseTerminal
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.OpenTerminal
import net.ultraremote.app.proto.ResizeTerminal
import net.ultraremote.app.proto.TerminalAction
import net.ultraremote.app.proto.TerminalData
import net.ultraremote.app.proto.TerminalResponse
import net.ultraremote.app.terminal.CommandLine
import net.ultraremote.app.terminal.CommandLine.Phase
import net.ultraremote.app.terminal.CommandLine.State
import net.ultraremote.app.terminal.Terminal
import net.ultraremote.app.terminal.TerminalKeys

/**
 * RustDesk's command line (its "terminal"), on a connection of its own like files. The PC ends it together with
 * that connection: we don't ask for one that stays, because nobody may ever come back to close it.
 *
 * @param connect opens the connection; blocks, and throws with a reason when it can't.
 */
class RustDeskCommandLine(private val connect: () -> FileLink) : CommandLine {

    private val _state = MutableStateFlow(State())
    override val state = _state.asStateFlow()
    private val _terminal = MutableStateFlow(Terminal(80, 24))
    override val terminal = _terminal.asStateFlow()
    private val _changes = MutableStateFlow(0)
    override val changes = _changes.asStateFlow()
    private val _typed = MutableStateFlow(0)
    override val typed = _typed.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    /** One command line, from opening to its end. */
    private class Run(val terminal: Terminal, val toPc: Channel<TerminalAction>) {
        @Volatile var link: FileLink? = null
    }

    /** Guarded by lock for writing. */
    @Volatile private var run: Run? = null
    private var closed = false

    override fun open(columns: Int, rows: Int) {
        val r = synchronized(lock) {
            if (closed || run != null) return
            val toPc = Channel<TerminalAction>(Channel.UNLIMITED)
            Run(Terminal(columns, rows) { toPc.trySend(data(it)) }, toPc).also { run = it }
        }
        _terminal.value = r.terminal
        _state.value = State(Phase.OPENING)
        scope.launch {
            val problem = try {
                val link = connect()
                r.link = link
                if (run !== r) return@launch link.close() // closed meanwhile
                serve(r, link)
            } catch (e: Exception) {
                if (_state.value.phase == Phase.OPENING) "Can't open a command line: ${e.message}" else LOST
            }
            end(r, problem)
        }
    }

    /** @return why it ended. */
    private fun serve(r: Run, link: FileLink): String {
        // The size may have changed while connecting.
        link.send(message(TerminalAction.newBuilder().setOpen(
            OpenTerminal.newBuilder().setTerminalId(ID).setRows(r.terminal.rows).setCols(r.terminal.columns)
        ).build()))
        while (true) {
            val msg = link.receive() ?: return LOST
            when (msg.unionCase) {
                Message.UnionCase.TEST_DELAY -> if (!msg.testDelay.fromClient) link.send(msg) // keeps the connection open
                Message.UnionCase.MISC -> if (msg.misc.hasCloseReason()) return "The PC closed the command line."
                Message.UnionCase.TERMINAL_RESPONSE -> hear(r, link, msg.terminalResponse)?.let { return it }
                else -> {}
            }
        }
    }

    private fun hear(r: Run, link: FileLink, said: TerminalResponse): String? {
        when (said.unionCase) {
            TerminalResponse.UnionCase.OPENED -> {
                if (!said.opened.success) return "The PC couldn't start a command line: ${said.opened.message}"
                synchronized(lock) { if (run === r) _state.value = State(Phase.OPEN) }
                scope.launch {
                    // A connection that breaks here is noticed where it is read.
                    runCatching { for (action in r.toPc) link.send(message(action)) }
                }
            }
            TerminalResponse.UnionCase.DATA -> {
                val data = said.data.data.toByteArray()
                // What can't be unpacked is lost; the rest still makes sense.
                (if (said.data.compressed) Zstd.unpack(data, MAX_OUTPUT) else data)?.let(r.terminal::write)
                _changes.update { it + 1 }
            }
            TerminalResponse.UnionCase.CLOSED -> return "The command line has ended."
            // Before it is open, the PC's reason not to open it.
            TerminalResponse.UnionCase.ERROR ->
                if (_state.value.phase == Phase.OPENING) return "The PC couldn't start a command line: ${said.error.message}"
            else -> {}
        }
        return null
    }

    private fun end(r: Run, problem: String) {
        synchronized(lock) {
            if (run !== r) return
            run = null
            _state.value = State(Phase.ENDED, problem)
        }
        r.toPc.close()
        r.link?.close()
    }

    override fun resize(columns: Int, rows: Int) {
        val r = run ?: return
        if (r.terminal.columns == columns && r.terminal.rows == rows) return
        r.terminal.resize(columns, rows)
        _changes.update { it + 1 }
        // Sent after opening when that is still going on.
        r.toPc.trySend(TerminalAction.newBuilder()
            .setResize(ResizeTerminal.newBuilder().setTerminalId(ID).setRows(rows).setCols(columns)).build())
    }

    override fun type(event: InputEvent) {
        val r = run ?: return
        val text = TerminalKeys.of(event, r.terminal.otherArrows) ?: return
        r.toPc.trySend(data(text))
        _typed.update { it + 1 }
    }

    override fun paste(text: String) {
        val r = run ?: return
        r.toPc.trySend(data(TerminalKeys.pasted(text, r.terminal.marksPaste)))
        _typed.update { it + 1 }
    }

    override fun close() {
        val r = synchronized(lock) {
            _state.value = State()
            run.also { run = null }
        } ?: return
        stop(r)
    }

    /**
     * Asks the PC to stop it before the connection closes. A connection that just closes makes RustDesk press
     * Enter once more (`TerminalSession::stop`), and that could run a command that was only half typed.
     */
    private fun stop(r: Run) {
        r.toPc.close()
        scope.launch {
            val link = r.link ?: return@launch
            runCatching { link.send(message(TerminalAction.newBuilder().setClose(CloseTerminal.newBuilder().setTerminalId(ID)).build())) }
            link.close()
        }
    }

    /** The session lost its connection, so this one is most likely dead too. */
    fun connectionLost() { run?.let { end(it, LOST) } }

    /** The session is over: no new one can be opened. What was shown can still be read. */
    fun finish() {
        val r = synchronized(lock) {
            closed = true
            run?.also { _state.value = State(Phase.ENDED, "The session has ended.") }.also { run = null }
        } ?: return
        stop(r)
    }

    private fun data(text: String): TerminalAction = TerminalAction.newBuilder()
        .setData(TerminalData.newBuilder().setTerminalId(ID).setData(ByteString.copyFromUtf8(text))).build()

    private fun message(action: TerminalAction): Message = Message.newBuilder().setTerminalAction(action).build()

    private companion object {
        const val ID = 1
        const val MAX_OUTPUT = 4 * 1024 * 1024
        const val LOST = "The connection was lost, and the PC closed the command line with it."
    }
}
