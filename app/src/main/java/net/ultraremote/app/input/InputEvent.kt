package net.ultraremote.app.input

/**
 * Device-independent remote input events. The UI produces these; the protocol engine serializes
 * them to the peer. Coordinates are pixels of the shown remote screen, from its top-left corner.
 */
sealed interface InputEvent {

    data class MouseMove(val x: Int, val y: Int) : InputEvent

    /** @param modifiers held on a real keyboard; the PC would let go of any it isn't told about. */
    data class MouseButton(val button: Button, val down: Boolean, val x: Int, val y: Int, val modifiers: Set<Modifier> = emptySet()) : InputEvent

    /** One or more wheel notches; positive means the wheel turns away from the user (scrolls up). */
    data class MouseWheel(val notches: Int) : InputEvent

    data class Key(val key: RemoteKey, val modifiers: Set<Modifier> = emptySet()) : InputEvent

    /** A character pressed together with modifiers, such as Ctrl+C. */
    data class Shortcut(val char: Char, val modifiers: Set<Modifier>) : InputEvent

    data class Text(val text: String) : InputEvent

    /**
     * A key of a real keyboard goes down or up. [place] is where it sits, as a Windows scan code, so the PC's
     * own keyboard language decides what it types.
     */
    data class PhysicalKey(val place: Int, val down: Boolean, val capsLock: Boolean, val numLock: Boolean) : InputEvent

    enum class Button { LEFT, RIGHT, MIDDLE, BACK, FORWARD }

    enum class Modifier { CTRL, ALT, SHIFT, WIN }
}

enum class RemoteKey {
    ENTER, BACKSPACE, TAB, ESCAPE, DELETE, WINDOWS, HOME, END, PAGE_UP, PAGE_DOWN,
    LEFT, UP, DOWN, RIGHT, F4, F5, F11,
    /** Not real keys: requests that Windows accepts only from the PC program itself. */
    CTRL_ALT_DEL, LOCK_PC,
}
