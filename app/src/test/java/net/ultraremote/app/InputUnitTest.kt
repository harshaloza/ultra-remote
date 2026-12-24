package net.ultraremote.app

import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.InputEvent.Button
import net.ultraremote.app.input.InputEvent.Modifier
import net.ultraremote.app.input.KeyboardController
import net.ultraremote.app.input.MouseController
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.proto.ControlKey
import net.ultraremote.app.input.WINDOWS_SHORTCUTS
import net.ultraremote.app.protocol.rustdesk.InputMapper
import org.junit.Assert.assertEquals
import org.junit.Test

class InputUnitTest {

    private val sent = mutableListOf<InputEvent>()

    /** Masks as the host decodes them: type in the low 3 bits, button above. */
    @Test
    fun mouse_matches_rustdesk_masks_and_display_origin() {
        fun mouse(e: InputEvent) = InputMapper.toMessage(e, -1920, 10).mouseEvent.let { listOf(it.mask, it.x, it.y) }
        assertEquals(listOf(0, -1820, 60), mouse(InputEvent.MouseMove(100, 50)))
        assertEquals(listOf(9, -1820, 60), mouse(InputEvent.MouseButton(Button.LEFT, true, 100, 50)))
        assertEquals(listOf(10, -1820, 60), mouse(InputEvent.MouseButton(Button.LEFT, false, 100, 50)))
        assertEquals(listOf(17, -1820, 60), mouse(InputEvent.MouseButton(Button.RIGHT, true, 100, 50)))
        assertEquals(listOf(3, 0, -2), mouse(InputEvent.MouseWheel(-2))) // the origin must not leak into scrolling
    }

    @Test
    fun shortcut_and_text_are_encoded_for_the_host() {
        val copy = InputMapper.toMessage(InputEvent.Shortcut('c', setOf(Modifier.CTRL)), 0, 0).keyEvent
        assertEquals('c'.code, copy.chr)
        assertEquals(true, copy.press)
        assertEquals(listOf(ControlKey.Control), copy.modifiersList)
        assertEquals("hé", InputMapper.toMessage(InputEvent.Text("hé"), 0, 0).keyEvent.seq)
        for (k in RemoteKey.entries) InputMapper.toMessage(InputEvent.Key(k), 0, 0)
    }

    @Test
    fun shortcuts_send_the_keys_they_name() {
        val names = mapOf(
            ControlKey.Control to "Ctrl", ControlKey.Alt to "Alt", ControlKey.Shift to "Shift", ControlKey.Meta to "Win",
            ControlKey.Tab to "Tab", ControlKey.LeftArrow to "←", ControlKey.RightArrow to "→", ControlKey.UpArrow to "↑", ControlKey.DownArrow to "↓",
        )
        val all = WINDOWS_SHORTCUTS.flatMap { it.second }
        for (s in all) {
            val e = InputMapper.toMessage(s.event, 0, 0).keyEvent
            val key = if (e.hasChr()) e.chr.toChar().uppercase() else names[e.controlKey] ?: e.controlKey.name
            assertEquals(s.label, s.keys, (e.modifiersList.map { names[it] } + key).joinToString("+"))
            assertEquals(true, e.press) // key down and key up
        }
        assertEquals("every name once", all.size, all.map { it.label }.toSet().size)
        assertEquals("every combination once", all.size, all.map { it.keys }.toSet().size)
    }

    @Test
    fun a_shortcut_ignores_and_clears_what_is_held() {
        val kb = KeyboardController { sent += it }
        kb.toggle(Modifier.ALT)
        val copy = InputEvent.Shortcut('c', setOf(Modifier.CTRL))
        kb.press(copy)
        assertEquals(listOf<InputEvent>(copy), sent)
        assertEquals(emptySet<Modifier>(), kb.held.value)
    }

    @Test
    fun phone_keyboard_changes_become_keys() {
        val kb = KeyboardController { sent += it }
        kb.textChanged("xx", "xxhi\nyo")
        kb.textChanged("xxhte", "xxthe")
        val back = InputEvent.Key(RemoteKey.BACKSPACE)
        assertEquals(
            listOf(InputEvent.Text("hi"), InputEvent.Key(RemoteKey.ENTER), InputEvent.Text("yo"),
                back, back, back, InputEvent.Text("the")),
            sent,
        )
    }

    @Test
    fun held_modifiers_apply_to_one_key_only() {
        val kb = KeyboardController { sent += it }
        kb.toggle(Modifier.CTRL)
        kb.type("V")
        kb.type("v")
        assertEquals(listOf(InputEvent.Shortcut('v', setOf(Modifier.CTRL)), InputEvent.Text("v")), sent)
    }

    @Test
    fun trackpad_pointer_stays_on_screen_and_clicks_in_place() {
        val mouse = MouseController { sent += it }
        mouse.hostMoved(1900, 5)
        mouse.moveBy(500f, -50f, 1920, 1080)
        mouse.click(Button.LEFT)
        assertEquals(
            listOf(InputEvent.MouseMove(1919, 0), InputEvent.MouseButton(Button.LEFT, true, 1919, 0),
                InputEvent.MouseButton(Button.LEFT, false, 1919, 0)),
            sent,
        )
    }
}
