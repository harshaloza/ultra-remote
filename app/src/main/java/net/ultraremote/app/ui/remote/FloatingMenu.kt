package net.ultraremote.app.ui.remote

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.ultraremote.app.R
import kotlin.math.ceil
import kotlin.math.roundToInt

class MenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val unread: Int = 0,
    val ends: Boolean = false,
    val onClick: () -> Unit,
)

/** Where the button rests: at the left or right side, and how far down (0 is the top, 1 the bottom). */
data class ButtonPlace(val right: Boolean, val down: Float) {
    fun on(area: Size, button: Float, margin: Float) = Offset(
        if (right) area.width - button - margin else margin,
        margin + down * (area.height - button - 2 * margin).coerceAtLeast(0f),
    )

    companion object {
        /** The nearest place to rest for a button let go with its corner at [at]. */
        fun near(at: Offset, area: Size, button: Float, margin: Float) = ButtonPlace(
            right = at.x + button / 2 > area.width / 2,
            down = ((at.y - margin) / (area.height - button - 2 * margin).coerceAtLeast(1f)).coerceIn(0f, 1f),
        )
    }
}

/** The places of the menu's rows: beside the button, all on screen, and in more columns when it is low. */
fun menuRows(count: Int, area: Size, button: Rect, row: Size): List<Rect> {
    val perColumn = (area.height / row.height).toInt().coerceIn(1, count)
    val columns = ceil(count / perColumn.toFloat()).toInt()
    val used = ceil(count / columns.toFloat()).toInt()
    val width = columns * row.width
    val beside = if (button.center.x > area.width / 2) button.left - width else button.right
    val left = beside.coerceIn(0f, (area.width - width).coerceAtLeast(0f))
    val top = (button.center.y - used * row.height / 2).coerceIn(0f, (area.height - used * row.height).coerceAtLeast(0f))
    return List(count) { Rect(Offset(left + it / used * row.width, top + it % used * row.height), row) }
}

/**
 * One round button in place of the button bar. A tap opens the menu. Holding opens it too, and then
 * sliding to a row and letting go chooses it. Dragging it right away moves the button.
 */
@Composable
fun FloatingMenu(items: List<MenuItem>, place: ButtonPlace, onPlace: (ButtonPlace) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    /** The row under the finger that is holding. */
    var under by remember { mutableStateOf<Int?>(null) }
    /** The button's corner while it is dragged. */
    var dragged by remember { mutableStateOf<Offset?>(null) }
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(touches, open, dragged != null) {
        idle = false
        if (!open && dragged == null) {
            delay(IDLE_MS)
            idle = true
        }
    }
    val alpha by animateFloatAsState(if (idle) 0.4f else 1f, label = "floating button")
    val haptics = LocalHapticFeedback.current
    BackHandler(open) { open = false }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val density = LocalDensity.current
        val button = with(density) { BUTTON.toPx() }
        val margin = with(density) { MARGIN.toPx() }
        val at = dragged ?: place.on(area, button, margin)
        val rows = with(density) { menuRows(items.size, area, Rect(at, Size(button, button)).inflate(margin), Size(ROW_WIDTH.toPx(), ROW_HEIGHT.toPx())) }

        if (open) {
            // A tap beside the menu closes it, and doesn't reach the PC.
            Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { open = false } })
            items.forEachIndexed { i, item ->
                MenuRow(item, i == under, Modifier.offset { rows[i].topLeft.round() }) {
                    open = false
                    item.onClick()
                }
            }
        }

        val now by rememberUpdatedState(Current(area, button, margin, at, rows, items, onPlace))
        Box(
            Modifier.offset { at.round() }.size(BUTTON).alpha(alpha)
                .systemGestureExclusion() // sliding inwards from here must not be Android's Back
                .clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .semantics(mergeDescendants = true) {
                    contentDescription = if (open) "Close the menu" else "Open the menu"
                    role = Role.Button
                    onClick { open = !open; true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        touches++
                        var moved = false
                        val lifted = withTimeoutOrNull(HOLD_MS) {
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.consume()
                                if (!c.pressed) break
                                if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                    moved = true
                                    break
                                }
                            }
                            true
                        } ?: false
                        when {
                            moved && !open -> {
                                dragged = now.at
                                try {
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        c.consume()
                                        if (!c.pressed) break
                                        // The button moves along, so this is what it still lags behind the finger.
                                        dragged = now.run {
                                            val to = at + c.position - down.position
                                            Offset(
                                                to.x.coerceIn(0f, (area.width - button).coerceAtLeast(0f)),
                                                to.y.coerceIn(0f, (area.height - button).coerceAtLeast(0f)),
                                            )
                                        }
                                    }
                                } finally {
                                    dragged?.let { d -> now.run { onPlace(ButtonPlace.near(d, area, button, margin)) } }
                                    dragged = null
                                }
                            }
                            lifted -> open = !open && !moved
                            else -> {
                                open = true
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                var chosen: MenuItem? = null
                                try {
                                    while (true) {
                                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                        c.consume()
                                        val row = now.rows.indexOfFirst { it.contains(now.at + c.position) }
                                            .takeIf { now.items.getOrNull(it)?.enabled == true }
                                        if (!c.pressed) {
                                            chosen = row?.let { now.items[it] }
                                            break
                                        }
                                        if (row != under) {
                                            under = row
                                            if (row != null) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                    }
                                } finally {
                                    under = null
                                    open = false
                                }
                                chosen?.onClick?.invoke()
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val unread = items.sumOf { it.unread }
            BadgedBox({ if (unread > 0) Badge { Text("$unread") } }) {
                Icon(
                    painterResource(R.drawable.ic_session), contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

/** What the gesture needs of the newest layout while it goes on. */
private class Current(
    val area: Size, val button: Float, val margin: Float, val at: Offset,
    val rows: List<Rect>, val items: List<MenuItem>, val onPlace: (ButtonPlace) -> Unit,
)

@Composable
private fun MenuRow(item: MenuItem, chosen: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val content = when {
        chosen && item.ends -> colors.onErrorContainer
        chosen -> colors.onPrimaryContainer
        item.ends -> colors.error
        else -> colors.onSurface
    }
    val back = when {
        !chosen -> colors.surfaceContainerHigh
        item.ends -> colors.errorContainer
        else -> colors.primaryContainer
    }
    Row(
        modifier.size(ROW_WIDTH, ROW_HEIGHT).padding(2.dp).clip(MaterialTheme.shapes.medium).background(back)
            .clickable(enabled = item.enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tint = if (item.enabled) content else content.copy(alpha = 0.4f)
        BadgedBox({ if (item.unread > 0) Badge(Modifier.semantics { contentDescription = "New messages: ${item.unread}" }) { Text("${item.unread}") } }) {
            Icon(item.icon, contentDescription = null, tint = tint)
        }
        Text(item.label, style = MaterialTheme.typography.bodyLarge, color = tint, maxLines = 1, modifier = Modifier.padding(start = 14.dp))
    }
}

private fun Offset.round() = IntOffset(x.roundToInt(), y.roundToInt())

private val BUTTON = 56.dp
private val MARGIN = 8.dp
private val ROW_WIDTH = 184.dp
private val ROW_HEIGHT = 50.dp
private const val HOLD_MS = 250L
private const val IDLE_MS = 4_000L
