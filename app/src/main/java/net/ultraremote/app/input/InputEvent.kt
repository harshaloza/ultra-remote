package net.ultraremote.app.input

/**
 * Device-independent remote input events. The UI produces these; the protocol engine serializes
 * them to the peer. Coordinates are pixels of the shown remote screen, from its top-left corner.
 */
sealed interface InputEvent {

    data class MouseMove(val x: Int, val y: Int) : InputEvent

    data class MouseButton(val button: Button, val down: Boolean, val x: Int, val y: Int) : InputEvent

    /** One or more wheel notches; positive means the wheel turns away from the user (scrolls up). */
    data class MouseWheel(val notches: Int) : InputEvent

    data class Key(val key: RemoteKey, val modifiers: Set<Modifier> = emptySet()) : InputEvent

    /** A character pressed together with modifiers, such as Ctrl+C. */
    data class Shortcut(val char: Char, val modifiers: Set<Modifier>) : InputEvent

    data class Text(val text: String) : InputEvent

    enum class Button { LEFT, RIGHT }

    enum class Modifier { CTRL, ALT, SHIFT, WIN }
}

enum class RemoteKey {
    ENTER, BACKSPACE, TAB, ESCAPE, DELETE, WINDOWS, HOME, END, PAGE_UP, PAGE_DOWN,
    LEFT, UP, DOWN, RIGHT, F4, F5, F11,
    /** Not real keys: requests that Windows accepts only from RustDesk itself. */
    CTRL_ALT_DEL, LOCK_PC,
}
