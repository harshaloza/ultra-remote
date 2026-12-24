package net.ultraremote.app.input

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.ultraremote.app.input.InputEvent.Button

/** Turns pointer actions into [InputEvent]s and remembers where the remote pointer is. */
class MouseController(private val sink: (InputEvent) -> Unit) {

    data class Position(val x: Float, val y: Float)

    /** What is held on a real keyboard, for clicks such as Ctrl + click. */
    var modifiers: () -> Set<InputEvent.Modifier> = { emptySet() }

    private val _position = MutableStateFlow<Position?>(null)
    /** Null until the pointer's place is known. */
    val position: StateFlow<Position?> = _position.asStateFlow()

    /** The pointer was moved by someone at the PC. */
    fun hostMoved(x: Int, y: Int) {
        _position.value = Position(x.toFloat(), y.toFloat())
    }

    fun moveTo(x: Float, y: Float) {
        _position.value = Position(x, y)
        sink(InputEvent.MouseMove(x.toInt(), y.toInt()))
    }

    /** Move relative to the current place, staying inside a [width] x [height] screen. */
    fun moveBy(dx: Float, dy: Float, width: Int, height: Int) {
        val p = _position.value ?: Position(width / 2f, height / 2f)
        moveTo((p.x + dx).coerceIn(0f, width - 1f), (p.y + dy).coerceIn(0f, height - 1f))
    }

    fun press(button: Button) = button(button, true)

    fun release(button: Button) = button(button, false)

    fun click(button: Button) {
        press(button)
        release(button)
    }

    fun wheel(notches: Int) {
        if (notches != 0) sink(InputEvent.MouseWheel(notches))
    }

    private fun button(button: Button, down: Boolean) {
        val p = _position.value ?: return
        sink(InputEvent.MouseButton(button, down, p.x.toInt(), p.y.toInt(), modifiers()))
    }
}
