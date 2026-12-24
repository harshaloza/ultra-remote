package net.ultraremote.app.input

import android.view.KeyEvent
import net.ultraremote.app.input.InputEvent.Modifier

/** An activity that lets the session have the keys of a real keyboard before Android uses them. */
interface PhysicalKeyHost {
    /** Gets every key; gives true when it took it. */
    var onPhysicalKey: ((KeyEvent) -> Boolean)?
}

/** Passes on the keys of a keyboard connected to the phone, and remembers which are down. */
class PhysicalKeyboard(private val sink: (InputEvent) -> Unit) {

    private val down = LinkedHashSet<Int>()

    /** Ctrl, Alt, Shift and Win that are held right now. */
    val modifiers: Set<Modifier> get() = down.mapNotNullTo(LinkedHashSet()) { MODIFIERS[it] }

    /** @return false for a key that isn't the PC's business, such as volume. */
    fun key(event: KeyEvent): Boolean {
        val place = placeOf(event.keyCode, event.scanCode) ?: return false
        when (event.action) {
            // Android repeats a held key, just as a keyboard at the PC would.
            KeyEvent.ACTION_DOWN -> down += place
            KeyEvent.ACTION_UP -> if (!down.remove(place)) return true // went down before the session had the keys
            else -> return false
        }
        sink(InputEvent.PhysicalKey(place, event.action == KeyEvent.ACTION_DOWN, event.isCapsLockOn, event.isNumLockOn))
        return true
    }

    /** Lets go of everything, so that no key stays stuck on the PC. */
    fun releaseAll() {
        down.toList().asReversed().forEach { sink(InputEvent.PhysicalKey(it, false, capsLock = false, numLock = false)) }
        down.clear()
    }

    companion object {
        /** False for the on-screen keyboard and for keys an app or accessory makes up. */
        fun isReal(event: KeyEvent): Boolean =
            event.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0 && event.device?.isVirtual == false

        /** The Windows scan code of an Android key, or null. @param linux the key's own number on the keyboard. */
        fun placeOf(keyCode: Int, linux: Int = 0): Int? = if (linux == LINUX_102ND) 0x56 else PLACES[keyCode]

        /** Beside the left Shift on European keyboards. Android gives it the name of another key. */
        private const val LINUX_102ND = 86

        private val MODIFIERS = mapOf(
            0x1D to Modifier.CTRL, 0xE01D to Modifier.CTRL, 0x38 to Modifier.ALT, 0xE038 to Modifier.ALT,
            0x2A to Modifier.SHIFT, 0x36 to Modifier.SHIFT, 0xE05B to Modifier.WIN, 0xE05C to Modifier.WIN,
        )

        private val PLACES: Map<Int, Int> = buildMap {
            /** Keys that follow each other, from left to right. */
            fun row(first: Int, vararg keys: Int) = keys.forEachIndexed { i, k -> put(k, first + i) }
            row(
                0x01, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_4,
                KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_0,
                KeyEvent.KEYCODE_MINUS, KeyEvent.KEYCODE_EQUALS, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_TAB,
            )
            row(
                0x10, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_R, KeyEvent.KEYCODE_T,
                KeyEvent.KEYCODE_Y, KeyEvent.KEYCODE_U, KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_O, KeyEvent.KEYCODE_P,
                KeyEvent.KEYCODE_LEFT_BRACKET, KeyEvent.KEYCODE_RIGHT_BRACKET, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_CTRL_LEFT,
            )
            row(
                0x1E, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D, KeyEvent.KEYCODE_F, KeyEvent.KEYCODE_G,
                KeyEvent.KEYCODE_H, KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_K, KeyEvent.KEYCODE_L, KeyEvent.KEYCODE_SEMICOLON,
                KeyEvent.KEYCODE_APOSTROPHE, KeyEvent.KEYCODE_GRAVE, KeyEvent.KEYCODE_SHIFT_LEFT, KeyEvent.KEYCODE_BACKSLASH,
            )
            row(
                0x2C, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_B,
                KeyEvent.KEYCODE_N, KeyEvent.KEYCODE_M, KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD, KeyEvent.KEYCODE_SLASH,
                KeyEvent.KEYCODE_SHIFT_RIGHT, KeyEvent.KEYCODE_NUMPAD_MULTIPLY, KeyEvent.KEYCODE_ALT_LEFT, KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_CAPS_LOCK,
            )
            row(
                0x3B, KeyEvent.KEYCODE_F1, KeyEvent.KEYCODE_F2, KeyEvent.KEYCODE_F3, KeyEvent.KEYCODE_F4, KeyEvent.KEYCODE_F5,
                KeyEvent.KEYCODE_F6, KeyEvent.KEYCODE_F7, KeyEvent.KEYCODE_F8, KeyEvent.KEYCODE_F9, KeyEvent.KEYCODE_F10,
                KeyEvent.KEYCODE_NUM_LOCK, KeyEvent.KEYCODE_SCROLL_LOCK,
                KeyEvent.KEYCODE_NUMPAD_7, KeyEvent.KEYCODE_NUMPAD_8, KeyEvent.KEYCODE_NUMPAD_9, KeyEvent.KEYCODE_NUMPAD_SUBTRACT,
                KeyEvent.KEYCODE_NUMPAD_4, KeyEvent.KEYCODE_NUMPAD_5, KeyEvent.KEYCODE_NUMPAD_6, KeyEvent.KEYCODE_NUMPAD_ADD,
                KeyEvent.KEYCODE_NUMPAD_1, KeyEvent.KEYCODE_NUMPAD_2, KeyEvent.KEYCODE_NUMPAD_3, KeyEvent.KEYCODE_NUMPAD_0,
                KeyEvent.KEYCODE_NUMPAD_DOT,
            )
            row(0x57, KeyEvent.KEYCODE_F11, KeyEvent.KEYCODE_F12)
            put(KeyEvent.KEYCODE_NUMPAD_ENTER, 0xE01C)
            put(KeyEvent.KEYCODE_CTRL_RIGHT, 0xE01D)
            put(KeyEvent.KEYCODE_NUMPAD_DIVIDE, 0xE035)
            put(KeyEvent.KEYCODE_SYSRQ, 0xE037)
            put(KeyEvent.KEYCODE_ALT_RIGHT, 0xE038)
            row(0xE047, KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_PAGE_UP)
            put(KeyEvent.KEYCODE_DPAD_LEFT, 0xE04B)
            put(KeyEvent.KEYCODE_DPAD_RIGHT, 0xE04D)
            row(
                0xE04F, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_PAGE_DOWN,
                KeyEvent.KEYCODE_INSERT, KeyEvent.KEYCODE_FORWARD_DEL,
            )
            row(0xE05B, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT, KeyEvent.KEYCODE_MENU)
        }
    }
}
