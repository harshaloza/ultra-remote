package net.ultraremote.app.ui.remote

import android.view.InputDevice
import android.view.KeyEvent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import net.ultraremote.app.input.InputEvent.Button
import net.ultraremote.app.input.MouseController
import net.ultraremote.app.input.PhysicalKeyHost
import net.ultraremote.app.input.PhysicalKeyboard

/** While [on], a keyboard connected to the phone types on the PC. */
@Composable
fun PhysicalKeys(on: Boolean, keyboard: PhysicalKeyboard, mouse: MouseController) {
    val host = LocalContext.current as? PhysicalKeyHost ?: return
    // A menu or another app in front gets the keys itself, and we wouldn't see them go up.
    val active = on && LocalWindowInfo.current.isWindowFocused
    DisposableEffect(host, active, keyboard, mouse) {
        if (active) host.onPhysicalKey = { event -> PhysicalKeyboard.isReal(event) && (sideButton(event, mouse) || keyboard.key(event)) }
        onDispose {
            if (active) {
                host.onPhysicalKey = null
                keyboard.releaseAll()
            }
        }
    }
}

/** Android turns the side buttons of a mouse into keys. Its own Back would end the session. */
private fun sideButton(event: KeyEvent, mouse: MouseController): Boolean {
    val button = when (event.keyCode) {
        KeyEvent.KEYCODE_BACK -> Button.BACK
        KeyEvent.KEYCODE_FORWARD -> Button.FORWARD
        else -> return false
    }
    if (!event.isFromSource(InputDevice.SOURCE_MOUSE)) return false
    if (event.action == KeyEvent.ACTION_DOWN) { if (event.repeatCount == 0) mouse.press(button) } else mouse.release(button)
    return true
}

/** A mouse connected to the phone: the arrow is where it points, and all its buttons and its wheel work. */
suspend fun PointerInputScope.realMouse(mouse: MouseController, view: Viewport, onUse: (Boolean) -> Unit) = awaitPointerEventScope {
    var held = emptySet<Button>()
    var wheel = 0f
    var at = Offset.Unspecified
    fun goTo(p: Offset) = view.frame.toRemote(p).let { mouse.moveTo(it.x, it.y) }
    try {
        while (true) {
            val event = if (at.isSpecified && view.canPush(at, EDGE.toPx())) {
                withTimeoutOrNull(16) { awaitPointerEvent(PointerEventPass.Initial) }
            } else awaitPointerEvent(PointerEventPass.Initial)
            if (event == null) { // resting at the edge of an enlarged picture moves it along
                view.push(at, EDGE.toPx(), STEP.toPx())
                goTo(at)
                continue
            }
            val change = event.changes.firstOrNull { it.type == PointerType.Mouse }
            if (change == null) {
                at = Offset.Unspecified
                onUse(false)
                continue
            }
            onUse(true)
            if (event.type == PointerEventType.Exit) {
                if (held.isEmpty()) at = Offset.Unspecified
                continue
            }
            if (change.position != at) {
                at = change.position
                goTo(at)
            }
            if (event.type == PointerEventType.Scroll) {
                wheel -= change.scrollDelta.y // fine wheels turn by parts of a notch
                val notches = wheel.toInt()
                wheel -= notches
                mouse.wheel(notches)
            } else {
                val now = event.buttons.pressed()
                (held - now).forEach(mouse::release)
                (now - held).forEach(mouse::press)
                held = now
            }
            event.changes.forEach { it.consume() }
        }
    } finally {
        held.forEach(mouse::release) // never leave a button stuck on the PC
    }
}

private fun PointerButtons.pressed(): Set<Button> = buildSet {
    if (isPrimaryPressed) add(Button.LEFT)
    if (isSecondaryPressed) add(Button.RIGHT)
    if (isTertiaryPressed) add(Button.MIDDLE)
}

private val EDGE = 24.dp
/** Each 16 milliseconds. */
private val STEP = 6.dp
