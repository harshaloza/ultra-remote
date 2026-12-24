package net.ultraremote.app.terminal

import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.InputEvent.Modifier
import net.ultraremote.app.input.RemoteKey

/** Keys as a command line expects them, which is the way an xterm sends them. */
object TerminalKeys {

    /** Null when the key means nothing in a command line. @param otherArrows see [Terminal.otherArrows]. */
    fun of(event: InputEvent, otherArrows: Boolean): String? = when (event) {
        is InputEvent.Text -> event.text
        is InputEvent.Key -> key(event.key, event.modifiers, otherArrows)
        is InputEvent.Shortcut -> char(event.char, event.modifiers)
        else -> null
    }

    /** Line ends become Enter. Control characters are left out, so that a copied text can't press keys. */
    fun pasted(text: String, marked: Boolean): String {
        val clean = text.replace("\r\n", "\r").replace('\n', '\r').filter { it == '\r' || it == '\t' || !it.isISOControl() }
        return if (marked) "\u001b[200~$clean\u001b[201~" else clean
    }

    private fun char(c: Char, with: Set<Modifier>): String {
        val typed = when {
            Modifier.CTRL !in with -> if (Modifier.SHIFT in with) c.uppercase() else c.toString()
            c in 'a'..'z' || c in "@[\\]^_" -> (c.code and 0x1F).toChar().toString()
            c == ' ' -> "\u0000"
            else -> c.toString()
        }
        return if (Modifier.ALT in with) "\u001b$typed" else typed
    }

    private fun key(key: RemoteKey, with: Set<Modifier>, otherArrows: Boolean): String? {
        val alt = if (Modifier.ALT in with) "\u001b" else ""
        fun letter(c: Char) = modifiers(with).let { if (it > 1) "\u001b[1;$it$c" else if (otherArrows) "\u001bO$c" else "\u001b[$c" }
        fun number(n: Int) = modifiers(with).let { if (it > 1) "\u001b[$n;$it~" else "\u001b[$n~" }
        return when (key) {
            RemoteKey.ENTER -> "$alt\r"
            RemoteKey.BACKSPACE -> alt + if (Modifier.CTRL in with) "\b" else "\u007f"
            RemoteKey.TAB -> if (Modifier.SHIFT in with) "\u001b[Z" else "$alt\t"
            RemoteKey.ESCAPE -> "$alt\u001b"
            RemoteKey.UP -> letter('A')
            RemoteKey.DOWN -> letter('B')
            RemoteKey.RIGHT -> letter('C')
            RemoteKey.LEFT -> letter('D')
            RemoteKey.HOME -> letter('H')
            RemoteKey.END -> letter('F')
            RemoteKey.DELETE -> number(3)
            RemoteKey.PAGE_UP -> number(5)
            RemoteKey.PAGE_DOWN -> number(6)
            RemoteKey.F4 -> modifiers(with).let { if (it > 1) "\u001b[1;${it}S" else "\u001bOS" }
            RemoteKey.F5 -> number(15)
            RemoteKey.F11 -> number(23)
            RemoteKey.WINDOWS, RemoteKey.CTRL_ALT_DEL, RemoteKey.LOCK_PC -> null
        }
    }

    private fun modifiers(with: Set<Modifier>) =
        1 + (if (Modifier.SHIFT in with) 1 else 0) + (if (Modifier.ALT in with) 2 else 0) + (if (Modifier.CTRL in with) 4 else 0)
}
