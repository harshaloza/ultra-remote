package net.ultraremote.app

import net.ultraremote.app.chat.Chat
import net.ultraremote.app.chat.ChatWatch
import net.ultraremote.app.protocol.rustdesk.RustDeskSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTest {
    private val chat = Chat { 0 }
    private val heard = mutableListOf<String>()
    private val watch = ChatWatch({ heard += "shown ${it.text}" }, { heard += "notified ${it.text}" }, { heard += "cleared" })

    private fun fromPc(text: String) { chat.add(true, text); watch.update(chat.lines.value) }

    @Test fun messages_are_kept_in_order_and_cleaned() {
        assertNull(chat.add(false, " \n "))
        chat.add(false, " hello\n")
        val lost = chat.add(true, "नमस्ते 😀")!!
        chat.failed(lost.id)
        assertEquals(listOf("hello", "नमस्ते 😀"), chat.lines.value.map { it.text })
        assertEquals(listOf(false, true), chat.lines.value.map { it.failed })
        assertEquals(Chat.MAX_LENGTH, chat.add(true, "x".repeat(100_000))!!.text.length)
        repeat(600) { chat.add(true, "$it") }
        assertEquals(500, chat.lines.value.size)
    }

    @Test fun a_message_is_shown_and_counted_until_the_chat_is_opened() {
        fromPc("one"); fromPc("two")
        chat.add(false, "mine"); watch.update(chat.lines.value)
        assertEquals(listOf("shown one", "shown two"), heard)
        assertEquals(2, watch.unread.value)
        watch.setOpen(true)
        assertEquals(0, watch.unread.value)
        fromPc("three")
        assertEquals(2, heard.size)
        assertEquals(0, watch.unread.value)
    }

    @Test fun messages_that_arrive_together_all_count() {
        chat.add(true, "one"); chat.add(true, "two"); watch.update(chat.lines.value)
        assertEquals(2, watch.unread.value)
    }

    @Test fun in_another_app_there_is_a_notification() {
        watch.setAway(true); fromPc("one"); fromPc("two")
        assertEquals(listOf("notified one", "notified two"), heard)
        watch.setAway(false)
        assertEquals(listOf("cleared", "shown two"), heard.drop(2))
        assertEquals(2, watch.unread.value)
        watch.setAway(true); watch.setAway(false)
        assertEquals("not shown again", listOf("cleared"), heard.drop(4))
    }

    @Test fun coming_back_to_an_open_chat_reads_it() {
        watch.setOpen(true); watch.setAway(true); fromPc("one")
        assertEquals(1, watch.unread.value)
        watch.setAway(false)
        assertEquals(0, watch.unread.value)
        assertEquals(listOf("notified one", "cleared"), heard)
    }

    @Test fun what_was_said_is_never_logged() {
        assertFalse(RustDeskSession.Event.Said("secret").toString().contains("secret"))
        assertFalse(chat.add(true, "secret").toString().contains("secret"))
        assertTrue(chat.lines.value.isNotEmpty())
    }
}
