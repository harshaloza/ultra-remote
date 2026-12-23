package net.ultraremote.app.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Not a data class, so that logging one can't print what was said. */
class ChatLine(val id: Int, val fromPc: Boolean, val text: String, val timeMs: Long, val failed: Boolean = false)

/** What was said during one session. Kept in memory only, and gone with the session. */
class Chat(private val clock: () -> Long = System::currentTimeMillis) {
    private val _lines = MutableStateFlow<List<ChatLine>>(emptyList())
    /** Oldest first. */
    val lines: StateFlow<List<ChatLine>> = _lines.asStateFlow()

    private var lastId = 0

    /** @return the new line, or null when there is nothing in it. */
    @Synchronized
    fun add(fromPc: Boolean, text: String): ChatLine? {
        val clean = text.trim().take(MAX_LENGTH)
        if (clean.isEmpty()) return null
        val line = ChatLine(++lastId, fromPc, clean, clock())
        _lines.update { (it + line).takeLast(MAX_LINES) }
        return line
    }

    /** The connection was gone before it could be sent. */
    fun failed(id: Int) = _lines.update { all ->
        all.map { if (it.id == id) ChatLine(it.id, it.fromPc, it.text, it.timeMs, failed = true) else it }
    }

    companion object {
        const val MAX_LENGTH = 4_000
        private const val MAX_LINES = 500
    }
}

/**
 * Decides how the user hears about a message: on screen, as a notification, or not at all because the
 * chat is in front of them. Used on one thread.
 */
class ChatWatch(
    private val show: (ChatLine) -> Unit,
    private val notify: (ChatLine) -> Unit,
    private val clearNotification: () -> Unit,
) {
    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread.asStateFlow()

    private var open = false
    private var away = false
    private var missed: ChatLine? = null
    private var seenId = 0

    fun update(lines: List<ChatLine>) {
        val new = lines.filter { it.id > seenId }
        seenId = lines.lastOrNull()?.id ?: seenId
        for (line in new) if (line.fromPc) arrived(line)
    }

    private fun arrived(line: ChatLine) {
        if (open && !away) return
        _unread.value++
        if (away) { missed = line; notify(line) } else show(line)
    }

    fun setOpen(value: Boolean) {
        open = value
        if (open && !away) _unread.value = 0
    }

    fun setAway(value: Boolean) {
        away = value
        if (away) return
        clearNotification()
        if (open) _unread.value = 0 else missed?.let(show)
        missed = null
    }
}
