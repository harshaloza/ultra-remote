package net.ultraremote.app

import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.InputEvent.Modifier
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.terminal.Look
import net.ultraremote.app.terminal.Terminal
import net.ultraremote.app.terminal.TerminalKeys
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalTest {
    private val answers = mutableListOf<String>()
    private fun terminal(columns: Int = 20, rows: Int = 5) = Terminal(columns, rows) { answers += it }
    private fun Terminal.say(text: String) = also { write(text.toByteArray()) }
    private fun Terminal.rows() = view(rows, 0).lines.map { it.toString() }
    private fun Terminal.cursor() = view(rows, 0).run { cursorRow to cursorColumn }

    @Test fun prints_text_and_moves_the_cursor() {
        val t = terminal().say("PS C:\\> dir\r\n\r\none\ttwo\r\nabc\bX")
        assertEquals(listOf("PS C:\\> dir", "", "one     two", "abX", ""), t.rows())
        assertEquals(3 to 3, t.cursor())
        t.say("\u001b[?25l")
        assertEquals(-1, t.cursor().first)
    }

    @Test fun long_text_goes_on_in_the_next_row_and_is_copied_as_one_line() {
        val t = terminal(10).say("0123456789abcde\r\nend")
        assertEquals(listOf("0123456789", "abcde", "end"), t.rows().take(3))
        assertEquals("0123456789abcde\nend", t.text(100))
        // A row that is exactly full doesn't start a new one until there is more.
        assertEquals(0 to 9, terminal(10).say("0123456789").cursor())
        assertEquals("0123456789\nx", terminal(10).say("0123456789\r\nx").text(100))
    }

    @Test fun rows_that_leave_the_screen_can_be_scrolled_back_to() {
        val t = terminal().say((1..12).joinToString("\r\n") { "line $it" })
        assertEquals(listOf("line 8", "line 9", "line 10", "line 11", "line 12"), t.rows())
        assertEquals(7, t.historySize)
        assertEquals(listOf("line 6", "line 7"), t.view(2, 5).lines.map { it.toString() })
        // While the phone's keyboard covers part of it, the row being typed in is shown.
        assertEquals(listOf("line 11", "line 12"), t.view(2, 0).lines.map { it.toString() })
        assertEquals("line 1", t.view(2, 999).lines.first().toString())
        t.say("\u001b[3J")
        assertEquals(0, t.historySize)
        repeat(Terminal.MAX_HISTORY + 50) { t.say("x\r\n") }
        assertEquals(Terminal.MAX_HISTORY, t.historySize)
    }

    @Test fun answers_what_windows_asks_before_it_starts() {
        terminal().say("\r\nab\u001b[6n\u001b[c\u001b[5n")
        assertEquals(listOf("\u001b[2;3R", "\u001b[?62;22c", "\u001b[0n"), answers)
    }

    @Test fun colours_and_styles() {
        val looks = terminal().say("\u001b[1;91mA\u001b[38;5;9mB\u001b[38;2;1;2;3;44mC\u001b[7;4mD\u001b[mE\u001b[38:2::4:5:6mF").view(1, 0).lines[0].looks
        assertEquals(Look.withText(Look.BOLD, Look.numbered(9)), looks[0])
        assertEquals(looks[0], looks[1])
        assertEquals(Look.rgb(1, 2, 3), Look.text(looks[2]))
        assertEquals(Look.numbered(4), Look.back(looks[2]))
        assertEquals(looks[2] or Look.INVERSE or Look.UNDERLINE, looks[3])
        assertEquals(0L, looks[4])
        assertEquals(Look.rgb(4, 5, 6), Look.text(looks[5]))
    }

    @Test fun erases_inserts_and_deletes() {
        val t = terminal(8).say("abcdefgh\u001b[1;3H\u001b[2X")
        assertEquals("ab  efgh", t.rows()[0])
        assertEquals("ab  X", t.say("\u001b[1;5HX\u001b[K").rows()[0])
        assertEquals("ab X", t.say("\u001b[1;3H\u001b[P").rows()[0])
        assertEquals("ab -- X", t.say("\u001b[1;4H\u001b[3@--").rows()[0])
        t.say("\u001b[2J\u001b[H1\r\n2\r\n3\r\n4\r\n5\u001b[2;1H\u001b[L")
        assertEquals(listOf("1", "", "2", "3", "4"), t.rows())
        assertEquals(listOf("1", "2", "3", "4", ""), t.say("\u001b[M").rows())
        assertEquals("a---", t.say("\u001b[Ha-\u001b[2b").rows()[0])
    }

    @Test fun scrolling_a_part_leaves_the_rest() {
        val t = terminal().say("top\r\n1\r\n2\r\n3\r\nbottom\u001b[2;4r\u001b[4;1H\n4")
        assertEquals(listOf("top", "2", "3", "4", "bottom"), t.rows())
        assertEquals(listOf("top", "", "2", "3", "bottom"), t.say("\u001b[2;1H\u001bM").rows())
        assertEquals(0, t.historySize)
    }

    @Test fun an_editor_gets_a_screen_of_its_own() {
        val t = terminal().say("1\r\n2\r\n3\r\n4\r\n5\r\nPS> vim\u001b[?1049h\u001b[?1h\u001b[H~ file")
        assertEquals("~ file", t.rows()[0])
        assertEquals(0, t.historySize)
        assertTrue(t.otherArrows)
        t.resize(12, 4)
        t.say("\u001b[?1l\u001b[?1049l")
        assertEquals("PS> vim", t.rows().last())
        assertEquals(3 to 7, t.cursor())
    }

    @Test fun wide_characters_and_accents_keep_their_places() {
        val t = terminal(6).say("₹中e\u0301x")
        val line = t.view(1, 0).lines[0]
        assertEquals("₹中e\u0301x", line.toString())
        assertEquals('x'.code, line.chars[4])
        // Half of a wide character can't stay.
        assertEquals("₹ -éx".replace("é", "e\u0301"), t.say("\u001b[1;3H-").rows()[0])
        assertEquals(listOf("12345", "中"), terminal(6).say("12345中").rows().take(2))
        assertEquals("12345中", terminal(6).say("12345中").text(9))
    }

    @Test fun text_may_arrive_in_pieces() {
        val t = terminal()
        for (b in "é中\u001b[1;91mr\u001b]0;C:\\Windows\u0007e\u001b]8;;x\u001b\\d".toByteArray()) t.write(byteArrayOf(b))
        assertEquals("é中red", t.rows()[0])
        assertEquals("\uFFFDa", terminal().also { it.write(byteArrayOf(0xE2.toByte(), 'a'.code.toByte())) }.rows()[0])
    }

    @Test fun another_width_breaks_the_text_anew() {
        val t = terminal(10).say("0123456789abcde\r\nPS> hi")
        t.resize(8, 5)
        assertEquals(listOf("01234567", "89abcde", "PS> hi", "", ""), t.rows())
        assertEquals(2 to 6, t.cursor())
        t.resize(20, 5)
        assertEquals(listOf("0123456789abcde", "PS> hi"), t.rows().take(2))
        assertEquals(1 to 6, t.cursor())
        t.resize(5, 2)
        assertEquals(listOf("PS> h", "i"), t.rows())
        assertEquals("0123456789abcde\nPS> hi", t.text(100))
        t.resize(20, 5)
        assertEquals("0123456789abcde\nPS> hi", t.text(100))
    }

    @Test fun fewer_rows_keep_the_one_being_typed_in() {
        val t = terminal().say("1\r\n2\r\n3\r\n4\r\nPS>")
        t.resize(20, 2)
        assertEquals(listOf("4", "PS>"), t.rows())
        assertEquals(3, t.historySize)
        t.resize(20, 4)
        assertEquals(listOf("4", "PS>", "", ""), t.rows())
        assertEquals(1 to 3, t.cursor())
    }

    @Test fun nothing_a_program_prints_breaks_it() {
        val random = java.util.Random(7)
        val parts = listOf("\u001b[", "\u001b", ";", "?", "9999", "1", "3", "中", "e\u0301", "text", "\r\n", "\b", "\t") + ('@'..'~').map { "$it" }
        repeat(300) {
            val t = terminal(1 + random.nextInt(12), 1 + random.nextInt(6))
            repeat(300) {
                if (random.nextInt(25) == 0) t.resize(1 + random.nextInt(12), 1 + random.nextInt(6))
                if (random.nextInt(6) == 0) t.say("\u001b[${random.nextInt(9)};${random.nextInt(14)}${"HfrABCDXPLM@STJKbdhl".random(kotlin.random.Random(it))}")
                t.say(parts[random.nextInt(parts.size)])
                val view = t.view(1 + random.nextInt(8), random.nextInt(9))
                assertTrue(view.lines.all { line -> line.columns >= 1 } && view.cursorColumn in 0 until t.columns)
                assertEquals(t.rows, t.view(t.rows, 0).lines.size)
            }
            t.text(100)
        }
    }

    @Test fun keys_as_a_terminal_sends_them() {
        fun key(k: RemoteKey, vararg with: Modifier, other: Boolean = false) = TerminalKeys.of(InputEvent.Key(k, with.toSet()), other)
        assertEquals("dir ä", TerminalKeys.of(InputEvent.Text("dir ä"), false))
        assertEquals("\r", key(RemoteKey.ENTER))
        assertEquals("\u007f", key(RemoteKey.BACKSPACE))
        assertEquals("\u001b[A", key(RemoteKey.UP))
        assertEquals("\u001bOA", key(RemoteKey.UP, other = true))
        assertEquals("\u001b[1;5D", key(RemoteKey.LEFT, Modifier.CTRL, other = true))
        assertEquals("\u001b[Z", key(RemoteKey.TAB, Modifier.SHIFT))
        assertEquals("\u001b[3~", key(RemoteKey.DELETE))
        assertNull(key(RemoteKey.LOCK_PC))
        assertEquals("\u0003", TerminalKeys.of(InputEvent.Shortcut('c', setOf(Modifier.CTRL)), false))
        assertEquals("\u001bb", TerminalKeys.of(InputEvent.Shortcut('b', setOf(Modifier.ALT)), false))
        assertNull(TerminalKeys.of(InputEvent.MouseMove(1, 2), false))
    }

    @Test fun pasted_text_cannot_press_keys() {
        assertEquals("a\rb\rc[201~", TerminalKeys.pasted("a\r\nb\nc\u001b[201~\u0003", marked = false))
        assertEquals("\u001b[200~a\u001b[201~", TerminalKeys.pasted("a", marked = true))
    }
}
