package net.ultraremote.app.input

import net.ultraremote.app.input.InputEvent.Modifier
import net.ultraremote.app.input.InputEvent.Modifier.ALT
import net.ultraremote.app.input.InputEvent.Modifier.CTRL
import net.ultraremote.app.input.InputEvent.Modifier.SHIFT
import net.ultraremote.app.input.InputEvent.Modifier.WIN

/** A key combination of Windows. @param keys as people write it. */
class WindowsShortcut(val label: String, val keys: String, val event: InputEvent)

/** Win+L is not here: Windows ignores it unless a real keyboard sends it. The session menu can lock the PC. */
val WINDOWS_SHORTCUTS: List<Pair<String, List<WindowsShortcut>>> = listOf(
    "Edit" to listOf(
        char("Copy", 'c', CTRL), char("Paste", 'v', CTRL), char("Cut", 'x', CTRL),
        char("Undo", 'z', CTRL), char("Redo", 'y', CTRL), char("Select all", 'a', CTRL),
        char("Save", 's', CTRL), char("Find", 'f', CTRL), char("Print", 'p', CTRL),
    ),
    "Windows" to listOf(
        key("Last window", RemoteKey.TAB, "Tab", ALT), key("All windows", RemoteKey.TAB, "Tab", WIN), char("Desktop", 'd', WIN),
        char("Explorer", 'e', WIN), char("Search", 's', WIN), char("Settings", 'i', WIN),
        key("Snap left", RemoteKey.LEFT, "←", WIN), key("Snap right", RemoteKey.RIGHT, "→", WIN), key("Maximise", RemoteKey.UP, "↑", WIN),
        key("Minimise", RemoteKey.DOWN, "↓", WIN), char("Run", 'r', WIN), key("Close window", RemoteKey.F4, "F4", ALT),
    ),
    "Browser" to listOf(
        char("New tab", 't', CTRL), char("Close tab", 'w', CTRL), char("Reopen tab", 't', CTRL, SHIFT),
        key("Back", RemoteKey.LEFT, "←", ALT), key("Forward", RemoteKey.RIGHT, "→", ALT), key("Reload", RemoteKey.F5, "F5"),
    ),
)

private fun char(label: String, char: Char, vararg with: Modifier) =
    WindowsShortcut(label, name(with, char.uppercase()), InputEvent.Shortcut(char, with.toSet()))

private fun key(label: String, key: RemoteKey, name: String, vararg with: Modifier) =
    WindowsShortcut(label, name(with, name), InputEvent.Key(key, with.toSet()))

private fun name(with: Array<out Modifier>, key: String) =
    (with.map { it.name.lowercase().replaceFirstChar(Char::uppercase) } + key).joinToString("+")
