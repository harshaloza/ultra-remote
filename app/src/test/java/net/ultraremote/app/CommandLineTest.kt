package net.ultraremote.app

import com.github.luben.zstd.Zstd
import com.google.protobuf.ByteString
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.proto.*
import net.ultraremote.app.protocol.rustdesk.FileLink
import net.ultraremote.app.protocol.rustdesk.RustDeskCommandLine
import net.ultraremote.app.terminal.CommandLine.Phase
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Follows rustdesk src/server/terminal_service.rs. */
private class ShellPc : FileLink {
    override val windows = true
    private val toPhone = LinkedBlockingQueue<Any>()
    private val heard = LinkedBlockingQueue<Message>()
    @Volatile var closed = false

    override fun send(msg: Message) { check(!closed) { "socket closed" }; heard.put(msg) }
    override fun receive() = toPhone.take() as? Message
    override fun close() { closed = true; toPhone.put(Unit) }

    fun hear(): Message = checkNotNull(heard.poll(5, TimeUnit.SECONDS)) { "nothing heard" }
    fun hearText(): String = hear().terminalAction.data.data.toStringUtf8()
    fun nothingMore() = assertNull(heard.poll(200, TimeUnit.MILLISECONDS))
    fun ping() = toPhone.put(Message.newBuilder().setTestDelay(TestDelay.getDefaultInstance()).build())
    fun answer(b: TerminalResponse.Builder.() -> Unit) =
        toPhone.put(Message.newBuilder().setTerminalResponse(TerminalResponse.newBuilder().apply(b)).build())
    fun opened() = answer { setOpened(TerminalOpened.newBuilder().setTerminalId(1).setSuccess(true).setMessage("Terminal opened")) }
    fun print(text: String, packed: Boolean = false) = answer {
        val bytes = text.toByteArray()
        setData(TerminalData.newBuilder().setTerminalId(1).setCompressed(packed).setData(ByteString.copyFrom(if (packed) Zstd.compress(bytes) else bytes)))
    }
}

class CommandLineTest {
    private val pcs = LinkedBlockingQueue<ShellPc>()
    private val gate = CountDownLatch(1)
    private var slow = false
    private var refuse = ""
    private val line = RustDeskCommandLine {
        val pc = ShellPc()
        pcs += pc
        if (slow) gate.await()
        if (refuse.isNotEmpty()) error(refuse)
        pc
    }

    @After fun end() = line.finish()

    private fun until(phase: Phase) = runBlocking { withTimeout(5_000) { line.state.first { it.phase == phase } } }
    private fun shows(text: String) = runBlocking { withTimeout(5_000) { line.changes.first { line.terminal.value.text(100) == text } } }
    private fun pc() = checkNotNull(pcs.poll(5, TimeUnit.SECONDS)) { "never connected" }
    private fun start(): ShellPc {
        line.open(50, 20)
        val pc = pc()
        assertEquals(50, pc.hear().terminalAction.open.cols)
        pc.opened()
        until(Phase.OPEN)
        return pc
    }

    @Test fun types_and_shows_the_answer() {
        val pc = start()
        line.type(InputEvent.Text("dir"))
        line.type(InputEvent.Key(RemoteKey.ENTER))
        assertEquals("dir", pc.hearText())
        assertEquals("\r", pc.hearText())
        pc.print("PS> dir\r\n")
        pc.print("file.txt\r\n".repeat(80), packed = true)
        shows("PS> dir\n" + "file.txt\n".repeat(79) + "file.txt")
        assertEquals(2, line.typed.value)
        line.paste("a\nb")
        assertEquals("a\rb", pc.hearText())
        pc.print("\u001b[?1h\u001b[?2004h.")
        runBlocking { withTimeout(5_000) { line.changes.first { line.terminal.value.marksPaste } } }
        line.type(InputEvent.Key(RemoteKey.UP))
        line.paste("a")
        assertEquals("\u001bOA", pc.hearText())
        assertEquals("\u001b[200~a\u001b[201~", pc.hearText())
    }

    @Test fun answers_windows_and_keeps_the_connection_open() {
        val pc = start()
        pc.print("\u001b[6n")
        assertEquals("\u001b[1;1R", pc.hearText())
        pc.ping()
        assertTrue(pc.hear().hasTestDelay())
    }

    @Test fun tells_the_pc_a_new_size_once() {
        val pc = start()
        line.resize(50, 10)
        line.resize(50, 10)
        assertEquals(10, pc.hear().terminalAction.resize.rows)
        pc.nothingMore()
    }

    @Test fun a_size_that_changes_while_connecting_is_used() {
        slow = true
        line.open(50, 20)
        val pc = pc()
        line.resize(40, 9)
        line.type(InputEvent.Text("early"))
        gate.countDown()
        assertEquals(9, pc.hear().terminalAction.open.rows)
        pc.nothingMore() // nothing before the PC is ready
        pc.opened()
        assertEquals(40, pc.hear().terminalAction.resize.cols)
        assertEquals("early", pc.hearText())
    }

    @Test fun exit_ends_it_and_a_new_one_can_be_started() {
        val pc = start()
        pc.print("bye")
        pc.answer { setClosed(TerminalClosed.newBuilder().setTerminalId(1)) }
        assertEquals("The command line has ended.", until(Phase.ENDED).message)
        runBlocking { withTimeout(5_000) { while (!pc.closed) kotlinx.coroutines.delay(10) } }
        assertEquals("bye", line.terminal.value.text(9))
        line.type(InputEvent.Text("x")) // nobody there
        start()
        assertEquals("", line.terminal.value.text(9))
    }

    @Test fun closing_it_tells_the_pc() {
        val pc = start()
        line.close()
        assertTrue(pc.hear().terminalAction.hasClose())
        assertEquals(Phase.NONE, line.state.value.phase)
        start()
    }

    @Test fun closed_while_connecting() {
        slow = true
        line.open(50, 20)
        val pc = pc()
        line.close()
        gate.countDown()
        runBlocking { withTimeout(5_000) { while (!pc.closed) kotlinx.coroutines.delay(10) } }
        assertEquals(Phase.NONE, line.state.value.phase)
        pc.nothingMore()
    }

    @Test fun says_why_it_does_not_open() {
        refuse = "it doesn't allow a command line"
        line.open(50, 20)
        assertEquals("Can't open a command line: it doesn't allow a command line", until(Phase.ENDED).message)
        refuse = ""
        pcs.clear()
        line.open(50, 20)
        val pc = pc()
        pc.hear()
        pc.answer { setError(TerminalError.newBuilder().setMessage("Failed to open PTY")) }
        assertEquals("The PC couldn't start a command line: Failed to open PTY", until(Phase.ENDED).message)
    }

    @Test fun a_lost_connection_and_the_end_of_the_session() {
        val pc = start()
        pc.close()
        assertTrue(until(Phase.ENDED).message.startsWith("The connection was lost"))
        start()
        line.connectionLost()
        assertTrue(until(Phase.ENDED).message.startsWith("The connection was lost"))
        val last = start()
        line.finish()
        assertEquals("The session has ended.", until(Phase.ENDED).message)
        assertTrue("stopped without pressing Enter", last.hear().terminalAction.hasClose())
        runBlocking { withTimeout(5_000) { while (!last.closed) kotlinx.coroutines.delay(10) } }
        line.open(50, 20)
        assertEquals(Phase.ENDED, line.state.value.phase)
    }
}
