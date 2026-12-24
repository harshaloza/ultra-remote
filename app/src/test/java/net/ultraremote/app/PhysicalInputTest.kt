package net.ultraremote.app

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.InputEvent.Button
import net.ultraremote.app.input.InputEvent.Modifier
import net.ultraremote.app.input.PhysicalKeyboard
import net.ultraremote.app.proto.ControlKey
import net.ultraremote.app.proto.KeyboardMode
import net.ultraremote.app.protocol.rustdesk.InputMapper
import net.ultraremote.app.ui.remote.Viewport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicalInputTest {

    /** The first and last of every row, against Microsoft's table of scan codes. */
    @Test fun keys_have_the_places_windows_expects() {
        val expected = mapOf(
            KeyEvent.KEYCODE_ESCAPE to 0x01, KeyEvent.KEYCODE_1 to 0x02, KeyEvent.KEYCODE_0 to 0x0B, KeyEvent.KEYCODE_DEL to 0x0E,
            KeyEvent.KEYCODE_TAB to 0x0F, KeyEvent.KEYCODE_Q to 0x10, KeyEvent.KEYCODE_P to 0x19, KeyEvent.KEYCODE_ENTER to 0x1C,
            KeyEvent.KEYCODE_CTRL_LEFT to 0x1D, KeyEvent.KEYCODE_A to 0x1E, KeyEvent.KEYCODE_L to 0x26, KeyEvent.KEYCODE_GRAVE to 0x29,
            KeyEvent.KEYCODE_SHIFT_LEFT to 0x2A, KeyEvent.KEYCODE_BACKSLASH to 0x2B, KeyEvent.KEYCODE_Z to 0x2C, KeyEvent.KEYCODE_M to 0x32,
            KeyEvent.KEYCODE_SLASH to 0x35, KeyEvent.KEYCODE_SHIFT_RIGHT to 0x36, KeyEvent.KEYCODE_ALT_LEFT to 0x38,
            KeyEvent.KEYCODE_SPACE to 0x39, KeyEvent.KEYCODE_CAPS_LOCK to 0x3A, KeyEvent.KEYCODE_F1 to 0x3B, KeyEvent.KEYCODE_F10 to 0x44,
            KeyEvent.KEYCODE_NUM_LOCK to 0x45, KeyEvent.KEYCODE_NUMPAD_7 to 0x47, KeyEvent.KEYCODE_NUMPAD_ADD to 0x4E,
            KeyEvent.KEYCODE_NUMPAD_DOT to 0x53, KeyEvent.KEYCODE_F11 to 0x57, KeyEvent.KEYCODE_F12 to 0x58,
            KeyEvent.KEYCODE_NUMPAD_ENTER to 0xE01C, KeyEvent.KEYCODE_CTRL_RIGHT to 0xE01D, KeyEvent.KEYCODE_ALT_RIGHT to 0xE038,
            KeyEvent.KEYCODE_MOVE_HOME to 0xE047, KeyEvent.KEYCODE_DPAD_UP to 0xE048, KeyEvent.KEYCODE_PAGE_UP to 0xE049,
            KeyEvent.KEYCODE_DPAD_LEFT to 0xE04B, KeyEvent.KEYCODE_DPAD_RIGHT to 0xE04D, KeyEvent.KEYCODE_MOVE_END to 0xE04F,
            KeyEvent.KEYCODE_DPAD_DOWN to 0xE050, KeyEvent.KEYCODE_PAGE_DOWN to 0xE051, KeyEvent.KEYCODE_INSERT to 0xE052,
            KeyEvent.KEYCODE_FORWARD_DEL to 0xE053, KeyEvent.KEYCODE_META_LEFT to 0xE05B, KeyEvent.KEYCODE_META_RIGHT to 0xE05C,
            KeyEvent.KEYCODE_MENU to 0xE05D,
        )
        for ((key, place) in expected) assertEquals("key $key", place, PhysicalKeyboard.placeOf(key))
        assertEquals("beside the left Shift", 0x56, PhysicalKeyboard.placeOf(KeyEvent.KEYCODE_BACKSLASH, 86))
        for (key in listOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_HOME, KeyEvent.KEYCODE_POWER)) {
            assertNull("the phone keeps key $key", PhysicalKeyboard.placeOf(key))
        }
        val all = (0..400).mapNotNull { PhysicalKeyboard.placeOf(it) }
        assertEquals("no place twice", all.size, all.toSet().size)
    }

    @Test fun a_key_goes_down_and_up_by_its_place() {
        val down = InputMapper.toMessage(InputEvent.PhysicalKey(0xE04B, true, capsLock = true, numLock = false), 9, 9).keyEvent
        assertEquals(KeyboardMode.Map, down.mode)
        assertEquals(0xE04B, down.chr)
        assertTrue(down.down)
        assertFalse(down.press)
        assertEquals(listOf(ControlKey.CapsLock), down.modifiersList)
        assertFalse(InputMapper.toMessage(InputEvent.PhysicalKey(0x1E, false, false, false), 0, 0).keyEvent.down)
    }

    @Test fun every_mouse_button_and_held_keys_are_told() {
        val masks = Button.entries.associateWith { InputMapper.toMessage(InputEvent.MouseButton(it, true, 1, 2), 0, 0).mouseEvent.mask }
        assertEquals(mapOf(Button.LEFT to 9, Button.RIGHT to 17, Button.MIDDLE to 33, Button.BACK to 65, Button.FORWARD to 129), masks)
        val click = InputMapper.toMessage(InputEvent.MouseButton(Button.LEFT, true, 1, 2, setOf(Modifier.CTRL, Modifier.SHIFT)), 0, 0).mouseEvent
        assertEquals(setOf(ControlKey.Control, ControlKey.Shift), click.modifiersList.toSet())
    }

    @Test fun an_enlarged_picture_is_pushed_only_as_far_as_it_goes() {
        val view = Viewport()
        view.resize(Size(1000f, 500f), 0f, 2000, 1000)
        val right = Offset(995f, 250f)
        assertFalse("all of it is on screen", view.canPush(right, 24f))
        view.pinch(Offset(500f, 250f), Offset(500f, 250f), 2f)
        assertFalse("not at an edge", view.canPush(Offset(500f, 250f), 24f))
        assertTrue(view.canPush(right, 24f))
        val top = view.frame.top
        repeat(1000) { if (view.canPush(right, 24f)) view.push(right, 24f, 6f) }
        assertEquals(1000f, view.frame.left + view.frame.width, 1.5f)
        assertEquals("only sideways", top, view.frame.top, 1f)
        view.push(Offset(5f, 250f), 24f, 6f)
        assertTrue("comes back at once", view.frame.left + view.frame.width > 1004f)
    }
}
