package net.ultraremote.app.input

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import net.ultraremote.app.input.InputEvent.Modifier

class KeyboardController(private val sink: (InputEvent) -> Unit) {

    private val _held = MutableStateFlow(emptySet<Modifier>())
    /** Modifiers tapped on the key row; they apply to the next key only. */
    val held: StateFlow<Set<Modifier>> = _held.asStateFlow()

    fun toggle(modifier: Modifier) {
        _held.value = if (modifier in _held.value) _held.value - modifier else _held.value + modifier
    }

    fun key(key: RemoteKey) = sink(InputEvent.Key(key, takeHeld()))

    /** Sends a whole combination, whatever is held on the key row. */
    fun press(shortcut: InputEvent) {
        takeHeld()
        sink(shortcut)
    }

    fun type(text: String) {
        var rest = text
        if (rest.isNotEmpty() && rest[0] != '\n' && _held.value.isNotEmpty()) {
            sink(InputEvent.Shortcut(rest[0].lowercaseChar(), takeHeld()))
            rest = rest.drop(1)
        }
        // A newline inside text is ignored by many programs, so send a real Enter key.
        rest.split('\n').forEachIndexed { i, line ->
            if (i > 0) key(RemoteKey.ENTER)
            if (line.isNotEmpty()) sink(InputEvent.Text(line))
        }
    }

    /** Send whatever turns [old] into [new], as typed on the phone's keyboard. */
    fun textChanged(old: String, new: String) {
        val same = old.commonPrefixWith(new).length
        repeat(old.length - same) { key(RemoteKey.BACKSPACE) }
        type(new.substring(same))
    }

    private fun takeHeld(): Set<Modifier> = _held.value.also { _held.value = emptySet() }
}
