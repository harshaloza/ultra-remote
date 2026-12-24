package net.ultraremote.app.ui.remote

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.dp
import net.ultraremote.app.input.InputEvent.Button
import net.ultraremote.app.input.MouseController
import net.ultraremote.app.input.PointerFeel
import kotlin.math.abs

private enum class Start { TAP, MOVE, TWO_FINGERS, LONG_PRESS }

/**
 * Direct touch: tap = click, drag = drag, long press = right-click.
 * Trackpad: slide = move the pointer, tap = click there, long press then slide = drag.
 * Both: two fingers slide = scroll, two-finger tap = right-click, pinch = zoom and move the picture.
 */
suspend fun PointerInputScope.remoteGestures(
    mouse: MouseController,
    trackpad: () -> Boolean,
    feel: () -> PointerFeel,
    view: Viewport,
    onHold: () -> Unit,
) {
    var lastTapAt = 0L
    var lastTap = Offset.Unspecified
    var lastTarget = Offset.Unspecified

    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (down.type == PointerType.Mouse) return@awaitEachGesture // see realMouse
        val pad = trackpad()
        if (!pad && !view.frame.contains(down.position)) return@awaitEachGesture

        fun goTo(p: Offset) = view.frame.toRemote(p).let { mouse.moveTo(it.x, it.y) }
        fun slide(d: Offset) = view.frame.let {
            // Slow slides are precise, fast ones cover ground.
            val gain = it.scale * feel().arrowGain * if (d.getDistance() < SLOW_SLIDE_PX) 0.7f else 1.6f
            mouse.moveBy(d.x * gain, d.y * gain, it.remoteWidth, it.remoteHeight)
        }
        suspend fun AwaitPointerEventScope.hold(first: Offset?) {
            mouse.press(Button.LEFT)
            try {
                first?.let(::goTo)
                while (true) {
                    val c = pressedFingers().firstOrNull() ?: break
                    if (c.positionChange() != Offset.Zero) if (pad) slide(c.positionChange()) else goTo(c.position)
                }
            } finally {
                mouse.release(Button.LEFT) // never leave the button stuck on the PC
            }
        }
        suspend fun AwaitPointerEventScope.twoFingers() {
            val notch = NOTCH.toPx() / feel().scrollGain
            var travel = 0f
            var spread = 0f
            var scrolling = false
            var pinching = false
            var last = down.uptimeMillis
            while (true) {
                val fingers = pressedFingers { last = it }
                if (fingers.isEmpty()) break
                if (fingers.size < 2) continue
                val (a, b) = fingers
                val gap = (a.position - b.position).getDistance()
                val oldGap = (a.previousPosition - b.previousPosition).getDistance()
                if (!pinching) {
                    travel += (a.positionChange().y + b.positionChange().y) / 2
                    spread += gap - oldGap
                    // Whichever shows first decides, so a scroll never turns into a zoom halfway.
                    if (!scrolling && abs(spread) > PINCH_SLOP.toPx()) pinching = true
                }
                if (pinching) {
                    val from = (a.previousPosition + b.previousPosition) / 2f
                    val to = (a.position + b.position) / 2f
                    view.pinch(from, to, if (oldGap > 0f) gap / oldGap else 1f)
                    continue
                }
                val notches = (travel / notch).toInt()
                if (notches != 0) {
                    if (!scrolling && !pad) goTo(down.position) // scroll what is under the fingers
                    scrolling = true
                    travel -= notches * notch
                    mouse.wheel(if (feel().reversed) -notches else notches) // normally the page follows the fingers
                }
            }
            val quick = last - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis
            if (!scrolling && !pinching && quick) {
                if (!pad) goTo(down.position)
                mouse.click(Button.RIGHT)
            }
        }

        var moved = down.position
        val start = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            var result: Start? = null
            while (result == null) {
                val fingers = pressedFingers()
                result = when {
                    fingers.isEmpty() -> Start.TAP
                    fingers.size > 1 -> Start.TWO_FINGERS
                    (fingers[0].position - down.position).getDistance() > viewConfiguration.touchSlop -> {
                        moved = fingers[0].position
                        Start.MOVE
                    }
                    else -> null
                }
            }
            result
        } ?: Start.LONG_PRESS

        when (start) {
            Start.TAP -> {
                if (!pad) {
                    // Fingers never land twice on one spot, but Windows needs that for a double-click.
                    val again = down.uptimeMillis - lastTapAt < viewConfiguration.doubleTapTimeoutMillis &&
                        (down.position - lastTap).getDistance() < SAME_SPOT.toPx()
                    // Kept in PC pixels: the picture may slide between the two taps.
                    if (!again) {
                        lastTap = down.position
                        lastTarget = view.frame.toRemote(down.position)
                    }
                    mouse.moveTo(lastTarget.x, lastTarget.y)
                    lastTapAt = down.uptimeMillis
                }
                mouse.click(Button.LEFT)
            }
            Start.TWO_FINGERS -> twoFingers()
            Start.MOVE ->
                if (!pad) {
                    goTo(down.position)
                    hold(moved)
                } else {
                    while (true) {
                        val fingers = pressedFingers()
                        if (fingers.isEmpty()) break
                        if (fingers.size > 1) { twoFingers(); break }
                        if (fingers[0].positionChange() != Offset.Zero) slide(fingers[0].positionChange())
                    }
                }
            Start.LONG_PRESS -> {
                onHold()
                if (pad) {
                    hold(null)
                } else {
                    goTo(down.position)
                    mouse.click(Button.RIGHT)
                    while (pressedFingers().isNotEmpty()) Unit
                }
            }
        }
    }
}

/** The next touch event's fingers that are still down. */
private suspend fun AwaitPointerEventScope.pressedFingers(time: (Long) -> Unit = {}): List<PointerInputChange> {
    val changes = awaitPointerEvent().changes
    changes.firstOrNull()?.let { time(it.uptimeMillis) }
    return changes.filter { it.pressed }
}

private const val SLOW_SLIDE_PX = 6f
private val NOTCH = 24.dp
private val PINCH_SLOP = 16.dp
private val SAME_SPOT = 40.dp
