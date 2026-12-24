package net.ultraremote.app.terminal

/** How a character looks: colours and flags packed in one number. 0 is plain text. */
object Look {
    const val BOLD = 1L shl 50
    const val DIM = 1L shl 51
    const val ITALIC = 1L shl 52
    const val UNDERLINE = 1L shl 53
    const val INVERSE = 1L shl 54
    const val STRIKE = 1L shl 55
    const val HIDDEN = 1L shl 56
    private const val COLOUR = (1L shl 25) - 1
    private const val RGB = 1 shl 24

    /** A colour is 0 for the normal one, 1 to 256 for a numbered one, or has [RGB] set. */
    fun numbered(n: Int) = if (n in 0..255) n + 1 else 0
    fun rgb(r: Int, g: Int, b: Int) = RGB or ((r and 255) shl 16) or ((g and 255) shl 8) or (b and 255)
    fun isRgb(colour: Int) = colour and RGB != 0

    fun text(look: Long) = (look and COLOUR).toInt()
    fun back(look: Long) = (look shr 25 and COLOUR).toInt()
    fun withText(look: Long, colour: Int) = look and COLOUR.inv() or colour.toLong()
    fun withBack(look: Long, colour: Int) = look and (COLOUR shl 25).inv() or (colour.toLong() shl 25)
}

/** One row of characters. */
class Line(columns: Int) {
    /** Unicode code points; 0 is empty and [RIGHT_HALF] belongs to the wide character before it. */
    var chars = IntArray(columns)
        private set
    var looks = LongArray(columns)
        private set
    /** Accents and other marks drawn on top of a character. */
    var marks: Array<String?>? = null
        private set
    /** The text goes on in the next row only because this one was full. */
    var wrapped = false

    val columns get() = chars.size

    fun copy() = Line(0).also {
        it.chars = chars.copyOf(); it.looks = looks.copyOf(); it.marks = marks?.copyOf(); it.wrapped = wrapped
    }

    fun put(at: Int, char: Int, look: Long) {
        chars[at] = char
        looks[at] = look
        marks?.set(at, null)
    }

    fun mark(at: Int, mark: Int) {
        val all = marks ?: arrayOfNulls<String>(columns).also { marks = it }
        val old = all[at].orEmpty()
        if (old.length < MAX_MARKS) all[at] = old + String(Character.toChars(mark))
    }

    fun clear(from: Int, to: Int, look: Long) { for (i in from until to) put(i, 0, look) }

    /** Moves [n] cells within this row or to another one. */
    fun take(from: Line, at: Int, to: Int, n: Int) {
        System.arraycopy(from.chars, at, chars, to, n)
        System.arraycopy(from.looks, at, looks, to, n)
        if (from.marks != null || marks != null) {
            val all = marks ?: arrayOfNulls<String>(columns).also { marks = it }
            from.marks?.let { System.arraycopy(it, at, all, to, n) } ?: all.fill(null, to, to + n)
        }
    }

    fun widthTo(columns: Int) {
        if (columns < chars.size && chars[columns] == RIGHT_HALF) put(columns - 1, 0, looks[columns - 1])
        chars = chars.copyOf(columns)
        looks = looks.copyOf(columns)
        marks = marks?.copyOf(columns)
    }

    /** Without the empty rest of the row. */
    val used: Int get() {
        var n = columns
        while (n > 0 && chars[n - 1] == 0 && looks[n - 1] == 0L) n--
        return n
    }

    fun appendTo(out: StringBuilder) {
        val start = out.length
        // The last column stayed empty when a wide character didn't fit in it.
        val end = if (wrapped && chars.last() == 0) columns - 1 else columns
        for (i in 0 until end) when (val c = chars[i]) {
            RIGHT_HALF -> Unit
            0 -> out.append(' ')
            else -> { out.appendCodePoint(c); marks?.get(i)?.let(out::append) }
        }
        if (!wrapped) while (out.length > start && out.last() == ' ') out.setLength(out.length - 1)
    }

    override fun toString() = StringBuilder().also(::appendTo).toString()

    companion object {
        const val RIGHT_HALF = -1
        private const val MAX_MARKS = 16
    }
}

/**
 * The screen of a command line: turns what a program prints, with its xterm control sequences, into rows of
 * characters. Windows sends little more than text, colours, cursor moves and erasing, but programs such as
 * editors use most of what is here.
 *
 * May be used from any thread.
 *
 * @param answer sends the reply to a program's question about the terminal. Windows asks one at the start and
 *   prints nothing until it is answered.
 */
class Terminal(columns: Int, rows: Int, private val answer: (String) -> Unit = {}) {

    /** What to draw. @param cursorRow row in [lines], or -1 when the cursor isn't to be seen. */
    class View(val lines: List<Line>, val cursorRow: Int, val cursorColumn: Int)

    var columns = columns
        private set
    var rows = rows
        private set

    private var screen = blank(rows)
    private val history = ArrayDeque<Line>()
    /** How many rows ever left the screen at the top. */
    @Volatile var scrolledOff = 0L
        private set
    val historySize: Int get() = synchronized(this) { if (behind != null) 0 else history.size }

    private var row = 0
    private var column = 0
    /** The last column is filled; the next character goes to the next row. */
    private var full = false
    private var look = 0L
    private var top = 0
    private var bottom = rows - 1
    private var cursorShown = true
    private var wraps = true
    private var inserts = false
    private var lineDrawing = false
    private var lastChar = 0
    private var saved = Saved()

    private class Saved(val row: Int = 0, val column: Int = 0, val look: Long = 0, val lineDrawing: Boolean = false)

    /** The normal screen, while a program such as an editor uses the second one. */
    private var behind: Array<Line>? = null
    private var behindCursor = Saved()

    /** The program wants arrow keys in their other form. */
    @Volatile var otherArrows = false
        private set
    /** The program wants to know what is pasted and what is typed. */
    @Volatile var marksPaste = false
        private set

    // --- Reading ---

    /** @param back how many rows above the newest ones to start. @param fit rows that can be shown. */
    fun view(fit: Int, back: Int): View = synchronized(this) {
        val past = if (behind != null) 0 else history.size
        // When less fits than the PC was told, the row being typed in counts.
        val newest = past + (row + 1 - fit).coerceAtLeast(0)
        val first = (newest - back).coerceAtLeast(0)
        val lines = (first until minOf(first + fit, past + rows)).map { if (it < past) history[it] else screen[it - past].copy() }
        val cursor = past + row - first
        View(lines, if (cursorShown && cursor in lines.indices) cursor else -1, column)
    }

    /** The last [max] rows as text, without empty ones at the end. Rows that were only broken because they were full are joined. */
    fun text(max: Int): String = synchronized(this) {
        val all = if (behind != null) screen.toList() else history + screen
        val out = StringBuilder()
        for (line in all.dropLastWhile { it.used == 0 }.takeLast(max)) {
            line.appendTo(out)
            if (!line.wrapped) out.append('\n')
        }
        out.trimEnd('\n').toString()
    }

    // --- Size ---

    fun resize(newColumns: Int, newRows: Int): Unit = synchronized(this) {
        if (newColumns == columns && newRows == rows) return
        val oldColumns = columns
        columns = newColumns
        if (behind == null && newColumns != oldColumns) rewrap(newRows)
        else {
            if (behind == null) repeat(row + 1 - newRows) { remember(screen[it]) }
            val gone = (row + 1 - newRows).coerceAtLeast(0)
            screen = fitted(screen, gone, newRows)
            behind = behind?.let { fitted(it, (behindCursor.row + 1 - newRows).coerceAtLeast(0), newRows) }
            row -= gone
        }
        rows = newRows
        top = 0
        bottom = rows - 1
        full = false
        row = row.coerceIn(0, rows - 1)
        column = column.coerceIn(0, columns - 1)
    }

    private fun fitted(from: Array<Line>, skip: Int, newRows: Int) = Array(newRows) { i ->
        from.getOrNull(i + skip)?.also { if (it.columns != columns) it.widthTo(columns) } ?: Line(columns)
    }

    /** Breaks every text anew for the new width, the way Windows does, and keeps the top of the screen in place. */
    private fun rewrap(newRows: Int) {
        val old = history + screen
        val cursorAt = history.size + row
        val topAt = history.size
        val last = maxOf(cursorAt, old.indexOfLast { it.used > 0 })
        val out = ArrayList<Line>()
        var newCursor = 0
        var newColumn = 0
        var newTop = 0
        var at = 0
        while (at <= last) {
            var line = Line(columns)
            var filled = 0
            do {
                val from = old[at]
                val goesOn = from.wrapped && at < last
                val n = if (goesOn) from.columns else maxOf(from.used, if (at == cursorAt) column else 0)
                if (at == topAt) newTop = out.size
                var i = 0
                while (i < n) {
                    val wide = i + 1 < from.columns && from.chars[i + 1] == Line.RIGHT_HALF
                    val size = if (wide) 2 else 1
                    // A wide character that didn't fit left an empty last column behind.
                    val filler = goesOn && i == n - 1 && from.chars[i] == 0
                    if (!filler && filled + size > columns) {
                        line.wrapped = true
                        out += line
                        line = Line(columns)
                        filled = 0
                    }
                    if (at == cursorAt && column in i until i + size) { newCursor = out.size; newColumn = filled }
                    if (!filler && filled + size <= columns) { line.take(from, i, filled, size); filled += size }
                    i += size
                }
                if (at == cursorAt && column >= n) { newCursor = out.size; newColumn = filled }
                at++
            } while (goesOn)
            out += line
        }
        val start = maxOf(newTop, newCursor + 1 - newRows)
        history.clear()
        for (i in 0 until start) history += out[i]
        while (history.size > MAX_HISTORY) history.removeFirst()
        screen = Array(newRows) { out.getOrNull(start + it) ?: Line(columns) }
        row = newCursor - start
        column = newColumn
    }

    private fun remember(line: Line) {
        history += line
        scrolledOff++
        if (history.size > MAX_HISTORY) history.removeFirst()
    }

    private fun blank(rows: Int) = Array(rows) { Line(columns) }

    // --- Writing ---

    private enum class In { TEXT, ESCAPE, CHARSET, SKIP_ONE, SEQUENCE, STRING, STRING_ESCAPE }

    private var state = In.TEXT
    private val sequence = StringBuilder()
    private var codePoint = 0
    private var missing = 0

    fun write(bytes: ByteArray): Unit = synchronized(this) {
        for (byte in bytes) {
            val b = byte.toInt() and 255
            if (b and 0xC0 == 0x80 && missing > 0) {
                codePoint = codePoint shl 6 or (b and 0x3F)
                if (--missing == 0) take(if (Character.isValidCodePoint(codePoint)) codePoint else UNREADABLE)
                continue
            }
            if (missing > 0) { missing = 0; take(UNREADABLE) }
            when {
                b < 0x80 -> take(b)
                b in 0xC2..0xDF -> { codePoint = b and 0x1F; missing = 1 }
                b in 0xE0..0xEF -> { codePoint = b and 0x0F; missing = 2 }
                b in 0xF0..0xF4 -> { codePoint = b and 0x07; missing = 3 }
                else -> take(UNREADABLE)
            }
        }
    }

    private fun take(c: Int) {
        when (state) {
            In.STRING -> { if (c == BELL || c == CANCEL) state = In.TEXT else if (c == ESCAPE) state = In.STRING_ESCAPE; return }
            In.STRING_ESCAPE -> { state = In.TEXT; if (c == '\\'.code) return; state = In.ESCAPE }
            else -> Unit
        }
        if (c < 0x20 || c == 0x7F) return control(c)
        when (state) {
            In.TEXT -> if (c !in 0x80..0x9F) print(if (lineDrawing && c in 0x60..0x7E) LINES[c - 0x60].code else c)
            In.ESCAPE -> escape(c.toChar())
            In.CHARSET -> { lineDrawing = c == '0'.code; state = In.TEXT }
            In.SKIP_ONE -> state = In.TEXT
            In.SEQUENCE ->
                if (c in 0x40..0x7E) { state = In.TEXT; run(c.toChar()) }
                else if (sequence.length < MAX_SEQUENCE) sequence.appendCodePoint(c)
            else -> Unit
        }
    }

    private fun control(c: Int) {
        when (c) {
            ESCAPE -> state = In.ESCAPE
            CANCEL, 0x1A -> state = In.TEXT
            '\r'.code -> { column = 0; full = false }
            '\n'.code, 0x0B, 0x0C -> lineFeed()
            '\b'.code -> { if (column > 0) column--; full = false }
            '\t'.code -> { column = minOf(column / 8 * 8 + 8, columns - 1); full = false }
        }
    }

    private fun lineFeed() {
        full = false
        if (row == bottom) scrollUp(1) else if (row < rows - 1) row++
    }

    private fun print(c: Int) {
        val width = width(c)
        if (width == 0) {
            val at = if (full) column else column - 1
            if (at >= 0) screen[row].run { mark(if (chars[at] == Line.RIGHT_HALF && at > 0) at - 1 else at, c) }
            return
        }
        lastChar = c
        if (wraps && (full || column + width > columns)) {
            screen[row].wrapped = true
            column = 0
            lineFeed()
        }
        if (column + width > columns) column = columns - width
        if (column < 0) { column = 0; return } // a wide character on a screen of one column
        if (inserts) insertCells(width)
        val line = screen[row]
        tidy(line, column, width)
        line.put(column, c, look)
        if (width == 2) line.put(column + 1, Line.RIGHT_HALF, look)
        line.wrapped = line.wrapped && column + width < columns
        if (column + width == columns) { column = columns - 1; full = true } else { column += width; full = false }
    }

    /** Half of a wide character can't stay. */
    private fun tidy(line: Line, at: Int, n: Int) {
        if (at in line.chars.indices && line.chars[at] == Line.RIGHT_HALF && at > 0) line.put(at - 1, 0, line.looks[at - 1])
        val after = at + n
        if (after < columns && line.chars[after] == Line.RIGHT_HALF) line.put(after, 0, line.looks[after])
    }

    private fun escape(c: Char) {
        state = In.TEXT
        when (c) {
            '[' -> { sequence.setLength(0); state = In.SEQUENCE }
            ']', 'P', 'X', '^', '_' -> state = In.STRING // titles, links and the like
            '(' -> state = In.CHARSET
            ')', '*', '+', '#', '%', ' ' -> state = In.SKIP_ONE
            '7' -> saved = Saved(row, column, look, lineDrawing)
            '8' -> restore(saved)
            'D' -> lineFeed()
            'E' -> { column = 0; lineFeed() }
            'M' -> { full = false; if (row == top) scrollDown(1) else if (row > 0) row-- }
            'c' -> reset()
        }
    }

    private fun restore(to: Saved) {
        row = to.row.coerceIn(0, rows - 1)
        column = to.column.coerceIn(0, columns - 1)
        look = to.look
        lineDrawing = to.lineDrawing
        full = false
    }

    private fun reset() {
        secondScreen(false)
        screen = blank(rows)
        restore(Saved())
        saved = Saved()
        top = 0; bottom = rows - 1
        cursorShown = true; wraps = true; inserts = false; otherArrows = false; marksPaste = false
    }

    private fun run(end: Char) {
        val kind = sequence.firstOrNull()?.takeIf { it in "?><=" }
        val body = if (kind != null) sequence.substring(1) else sequence.toString()
        if (body.any { it in ' '..'/' }) return // cursor shapes and other things that don't matter here
        val numbers = body.split(';', ':').map { it.toIntOrNull()?.coerceIn(0, MAX_NUMBER) }
        fun n(i: Int, normal: Int) = numbers.getOrNull(i)?.takeIf { it > 0 } ?: normal
        if (kind != null) {
            when {
                kind == '?' && (end == 'h' || end == 'l') -> numbers.forEach { mode(it ?: 0, end == 'h') }
                kind == '>' && end == 'c' -> answer("\u001b[>0;10;1c")
                kind == '?' && end == 'J' -> erase(n(0, 0))
                kind == '?' && end == 'K' -> eraseRow(n(0, 0))
            }
            return
        }
        when (end) {
            'A' -> moveTo((row - n(0, 1)).coerceAtLeast(if (row >= top) top else 0), column)
            'B', 'e' -> moveTo((row + n(0, 1)).coerceAtMost(if (row <= bottom) bottom else rows - 1), column)
            'C', 'a' -> moveTo(row, column + n(0, 1))
            'D' -> moveTo(row, column - n(0, 1))
            'E' -> moveTo(row + n(0, 1), 0)
            'F' -> moveTo(row - n(0, 1), 0)
            'G', '`' -> moveTo(row, n(0, 1) - 1)
            'H', 'f' -> moveTo(n(0, 1) - 1, n(1, 1) - 1)
            'd' -> moveTo(n(0, 1) - 1, column)
            'J' -> erase(n(0, 0))
            'K' -> eraseRow(n(0, 0))
            'X' -> clearCells(row, column, (column + n(0, 1)).coerceAtMost(columns))
            '@' -> insertCells(n(0, 1))
            'P' -> deleteCells(n(0, 1))
            'L' -> if (row in top..bottom) { shift(row, bottom, -n(0, 1)); column = 0; full = false }
            'M' -> if (row in top..bottom) { shift(row, bottom, n(0, 1)); column = 0; full = false }
            'S' -> scrollUp(n(0, 1))
            'T' -> scrollDown(n(0, 1))
            'b' -> if (lastChar != 0) repeat(n(0, 1).coerceAtMost(columns * rows)) { print(lastChar) }
            'm' -> style(body)
            'h', 'l' -> if (4 in numbers) inserts = end == 'h'
            'r' -> {
                val from = n(0, 1) - 1
                val to = n(1, rows).coerceAtMost(rows) - 1
                if (from < to) { top = from; bottom = to; moveTo(0, 0) }
            }
            's' -> saved = Saved(row, column, look, lineDrawing)
            'u' -> restore(saved)
            'n' -> when (n(0, 0)) {
                5 -> answer("\u001b[0n")
                6 -> answer("\u001b[${row + 1};${column + 1}R")
            }
            'c' -> answer("\u001b[?62;22c")
        }
    }

    private fun mode(which: Int, on: Boolean) {
        when (which) {
            1 -> otherArrows = on
            7 -> wraps = on
            25 -> cursorShown = on
            47, 1047, 1049 -> secondScreen(on)
            2004 -> marksPaste = on
        }
    }

    private fun secondScreen(on: Boolean) {
        val normal = behind
        if (on && normal == null) {
            behind = screen
            behindCursor = Saved(row, column, look, lineDrawing)
            screen = blank(rows)
            full = false
        } else if (!on && normal != null) {
            screen = normal
            behind = null
            restore(behindCursor)
        }
        top = 0
        bottom = rows - 1
    }

    private fun moveTo(r: Int, c: Int) {
        row = r.coerceIn(0, rows - 1)
        column = c.coerceIn(0, columns - 1)
        full = false
    }

    /** Erased cells keep only the background colour. */
    private val erased get() = Look.withBack(0, Look.back(look))

    private fun clearCells(r: Int, from: Int, to: Int) {
        val line = screen[r]
        tidy(line, from, to - from)
        line.clear(from, to, erased)
        if (to == columns) line.wrapped = false
    }

    private fun eraseRow(what: Int) {
        full = false
        when (what) {
            0 -> clearCells(row, column, columns)
            1 -> clearCells(row, 0, column + 1)
            2 -> clearCells(row, 0, columns)
        }
    }

    private fun erase(what: Int) {
        when (what) {
            0 -> { eraseRow(0); for (r in row + 1 until rows) clearCells(r, 0, columns) }
            1 -> { eraseRow(1); for (r in 0 until row) clearCells(r, 0, columns) }
            2 -> for (r in 0 until rows) clearCells(r, 0, columns)
            3 -> history.clear()
        }
    }

    private fun insertCells(count: Int) {
        val line = screen[row]
        val n = count.coerceAtMost(columns - column)
        tidy(line, column, 0)
        line.take(line, column, column + n, columns - column - n)
        line.clear(column, column + n, erased)
        if (line.chars[columns - 1] != Line.RIGHT_HALF && width(line.chars[columns - 1]) == 2) line.put(columns - 1, 0, erased)
        full = false
    }

    private fun deleteCells(count: Int) {
        val line = screen[row]
        val n = count.coerceAtMost(columns - column)
        tidy(line, column, n)
        line.take(line, column + n, column, columns - column - n)
        line.clear(columns - n, columns, erased)
        line.wrapped = false
        full = false
    }

    private fun scrollUp(n: Int) {
        if (top == 0 && behind == null) repeat(n.coerceAtMost(bottom + 1)) { remember(screen[it]) }
        shift(top, bottom, n)
    }

    private fun scrollDown(n: Int) = shift(top, bottom, -n)

    /** Moves the rows [from]..[to] up by [n], or down when it is negative; new rows are empty. */
    private fun shift(from: Int, to: Int, n: Int) {
        val old = screen.copyOf()
        for (r in from..to) screen[r] = old.getOrNull(r + n)?.takeIf { r + n in from..to }
            ?: Line(columns).also { it.clear(0, columns, erased) }
    }

    private fun style(body: String) {
        // "38:2::1:2:3" and "38;2;1;2;3" mean the same; the first has an extra, empty, place.
        val all = body.replace("38:2::", "38;2;").replace("48:2::", "48;2;").split(';', ':').map { it.toIntOrNull() ?: 0 }
        var i = 0
        while (i < all.size) {
            when (val n = all[i]) {
                0 -> look = 0
                1 -> look = look or Look.BOLD
                2 -> look = look or Look.DIM
                3 -> look = look or Look.ITALIC
                4, 21 -> look = look or Look.UNDERLINE
                7 -> look = look or Look.INVERSE
                8 -> look = look or Look.HIDDEN
                9 -> look = look or Look.STRIKE
                22 -> look = look and (Look.BOLD or Look.DIM).inv()
                23 -> look = look and Look.ITALIC.inv()
                24 -> look = look and Look.UNDERLINE.inv()
                27 -> look = look and Look.INVERSE.inv()
                28 -> look = look and Look.HIDDEN.inv()
                29 -> look = look and Look.STRIKE.inv()
                in 30..37 -> look = Look.withText(look, Look.numbered(n - 30))
                in 90..97 -> look = Look.withText(look, Look.numbered(n - 82))
                in 40..47 -> look = Look.withBack(look, Look.numbered(n - 40))
                in 100..107 -> look = Look.withBack(look, Look.numbered(n - 92))
                39 -> look = Look.withText(look, 0)
                49 -> look = Look.withBack(look, 0)
                38, 48 -> {
                    val colour = when (all.getOrNull(i + 1)) {
                        5 -> { i += 2; Look.numbered(all.getOrElse(i) { 0 }) }
                        2 -> { i += 4; if (i < all.size) Look.rgb(all[i - 2], all[i - 1], all[i]) else 0 }
                        else -> return
                    }
                    look = if (n == 38) Look.withText(look, colour) else Look.withBack(look, colour)
                }
            }
            i++
        }
    }

    companion object {
        const val MAX_HISTORY = 3_000
        private const val MAX_SEQUENCE = 256
        private const val MAX_NUMBER = 9_999
        private const val BELL = 7
        private const val CANCEL = 0x18
        private const val ESCAPE = 0x1B
        private const val UNREADABLE = 0xFFFD
        /** The old line drawing characters, from ` to ~. */
        private const val LINES = "◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"

        /** Columns that a character takes. */
        fun width(c: Int): Int = when {
            c < 0x300 -> 1
            c == 0x200D || c in 0xFE00..0xFE0F || c in 0x1F3FB..0x1F3FF -> 0
            Character.getType(c).let { it == Character.NON_SPACING_MARK.toInt() || it == Character.ENCLOSING_MARK.toInt() || it == Character.FORMAT.toInt() } -> 0
            c in 0x1100..0x115F || c in 0x2E80..0x303E || c in 0x3041..0xA4CF || c in 0xA960..0xA97F || c in 0xAC00..0xD7A3 ||
                c in 0xF900..0xFAFF || c in 0xFE30..0xFE6F || c in 0xFF00..0xFF60 || c in 0xFFE0..0xFFE6 ||
                c in 0x1F300..0x1F64F || c in 0x1F680..0x1F6FF || c in 0x1F900..0x1F9FF || c in 0x20000..0x3FFFD -> 2
            else -> 1
        }
    }
}
