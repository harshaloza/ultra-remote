package net.ultraremote.app.protocol.pc

import net.ultraremote.app.input.InputEvent
import net.ultraremote.app.input.RemoteKey
import net.ultraremote.app.proto.ControlKey
import net.ultraremote.app.proto.KeyEvent
import net.ultraremote.app.proto.KeyboardMode
import net.ultraremote.app.proto.Message
import net.ultraremote.app.proto.MouseEvent

/**
 * [InputEvent] to the PC program's messages. The mouse mask is `type | button << 3`
 * (ultraremote/src/common.rs `input`; host side: src/server/input_service.rs).
 */
object InputMapper {
    private const val MOVE = 0
    private const val DOWN = 1
    private const val UP = 2
    private const val WHEEL = 3

    /** @param originX left edge of the shown display on the host's whole desktop; likewise [originY]. */
    fun toMessage(event: InputEvent, originX: Int, originY: Int): Message = when (event) {
        is InputEvent.MouseMove -> mouse(MOVE, event.x + originX, event.y + originY)
        is InputEvent.MouseButton -> {
            val button = when (event.button) {
                InputEvent.Button.LEFT -> 1
                InputEvent.Button.RIGHT -> 2
                InputEvent.Button.MIDDLE -> 4
                InputEvent.Button.BACK -> 8
                InputEvent.Button.FORWARD -> 16
            }
            mouse((if (event.down) DOWN else UP) or (button shl 3), event.x + originX, event.y + originY, event.modifiers)
        }
        is InputEvent.MouseWheel -> mouse(WHEEL, 0, event.notches)
        is InputEvent.Key -> key(event.modifiers) {
            // `press` makes the host do key down and key up; requests to the PC program itself are sent once.
            if (event.key == RemoteKey.CTRL_ALT_DEL || event.key == RemoteKey.LOCK_PC) setDown(true) else setPress(true)
            setControlKey(controlKey(event.key))
        }
        is InputEvent.Shortcut -> key(event.modifiers) { setPress(true).setChr(event.char.code) }
        is InputEvent.Text -> key(emptySet()) { setSeq(event.text) }
        is InputEvent.PhysicalKey -> Message.newBuilder().setKeyEvent(
            KeyEvent.newBuilder().setMode(KeyboardMode.Map).setDown(event.down).setChr(event.place).apply {
                // The host sets its own lock keys to these before the key.
                if (event.capsLock) addModifiers(ControlKey.CapsLock)
                if (event.numLock) addModifiers(ControlKey.NumLock)
            }
        ).build()
    }

    private fun mouse(mask: Int, x: Int, y: Int, modifiers: Set<InputEvent.Modifier> = emptySet()): Message =
        Message.newBuilder().setMouseEvent(
            MouseEvent.newBuilder().setMask(mask).setX(x).setY(y).addAllModifiers(modifiers.map(::controlKey))
        ).build()

    private fun key(modifiers: Set<InputEvent.Modifier>, build: KeyEvent.Builder.() -> Unit): Message {
        val event = KeyEvent.newBuilder().setMode(KeyboardMode.Legacy).apply(build)
        for (m in modifiers) event.addModifiers(controlKey(m))
        return Message.newBuilder().setKeyEvent(event).build()
    }

    private fun controlKey(modifier: InputEvent.Modifier): ControlKey = when (modifier) {
        InputEvent.Modifier.CTRL -> ControlKey.Control
        InputEvent.Modifier.ALT -> ControlKey.Alt
        InputEvent.Modifier.SHIFT -> ControlKey.Shift
        InputEvent.Modifier.WIN -> ControlKey.Meta
    }

    private fun controlKey(key: RemoteKey): ControlKey = when (key) {
        RemoteKey.ENTER -> ControlKey.Return
        RemoteKey.BACKSPACE -> ControlKey.Backspace
        RemoteKey.TAB -> ControlKey.Tab
        RemoteKey.ESCAPE -> ControlKey.Escape
        RemoteKey.DELETE -> ControlKey.Delete
        RemoteKey.WINDOWS -> ControlKey.Meta
        RemoteKey.HOME -> ControlKey.Home
        RemoteKey.END -> ControlKey.End
        RemoteKey.PAGE_UP -> ControlKey.PageUp
        RemoteKey.PAGE_DOWN -> ControlKey.PageDown
        RemoteKey.LEFT -> ControlKey.LeftArrow
        RemoteKey.UP -> ControlKey.UpArrow
        RemoteKey.DOWN -> ControlKey.DownArrow
        RemoteKey.RIGHT -> ControlKey.RightArrow
        RemoteKey.F4 -> ControlKey.F4
        RemoteKey.F5 -> ControlKey.F5
        RemoteKey.F11 -> ControlKey.F11
        RemoteKey.CTRL_ALT_DEL -> ControlKey.CtrlAltDel
        RemoteKey.LOCK_PC -> ControlKey.LockScreen
    }
}
