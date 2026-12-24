package net.ultraremote.app.ui.remote

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import net.ultraremote.app.R
import net.ultraremote.app.ui.LimitedText
import net.ultraremote.app.ui.theme.Motion
import kotlin.math.roundToInt

/**
 * @param on it is the one in use now.
 * @param children the choices in its second ring. It then does nothing itself.
 */
class MenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val on: Boolean = false,
    val unread: Int = 0,
    val ends: Boolean = false,
    val children: List<MenuItem> = emptyList(),
    val onClick: () -> Unit = {},
)

/**
 * One round button in place of the button bar, with a half circle of choices around it. Holding it
 * opens them; sliding to one and letting go chooses it. After a tap they stay open. Dragging the
 * button right away moves it.
 */
@Composable
fun FloatingMenu(items: List<MenuItem>, place: ButtonPlace, onPlace: (ButtonPlace) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    /** The choice whose second ring shows. */
    var expanded by remember { mutableStateOf<Int?>(null) }
    /** What the finger is on. */
    var under by remember { mutableStateOf<Target?>(null) }
    var dragging by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    var touches by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(touches, open, dragging) {
        idle = false
        if (!open && !dragging) {
            delay(IDLE_MS)
            idle = true
        }
    }
    val alpha = animateFloatAsState(if (idle) 0.4f else 1f, label = "floating button")
    val size = animateFloatAsState(if (pressed) 0.94f else 1f, tween(Motion.PRESS, easing = Motion.Out), label = "floating button press")
    val haptics = LocalHapticFeedback.current

    fun close() {
        open = false
        expanded = null
        under = null
    }
    BackHandler(open) { close() }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val density = LocalDensity.current.density
        val unit = density * MenuWheel.scale(area.height, density)
        val half = BUTTON.value / 2 * density
        val fromEdge = half + MARGIN.value * density
        val room = MenuWheel.room(area.height, density, fromEdge)
        val home = place.middle(area, fromEdge, room)
        val wheel = MenuWheel(home, place.right, area, unit, items.map { it.children.size })
        // Gestures outlive the layout they started in, so they must ask for everything through this.
        // Always write now.home, never home inside now.run { }: that is the old one from outside.
        val now by rememberUpdatedState(Current(area, half, room, home, wheel, items, onPlace))

        fun item(t: Target?): MenuItem? = t?.let { now.items.getOrNull(it.item) }?.let { if (t.child == null) it else it.children.getOrNull(t.child) }

        fun choose(t: Target?) {
            val chosen = item(t)?.takeIf { it.enabled }
            when {
                chosen == null -> close()
                chosen.children.isNotEmpty() -> { // let go on it: its choices stay for a second touch
                    under = null
                    expanded = t?.item
                }
                else -> {
                    close()
                    chosen.onClick()
                }
            }
        }

        /** Follows the finger over the wheel. [corner] is where the touched part of the screen starts. */
        suspend fun AwaitPointerEventScope.slide(finger: PointerId, first: Offset?, corner: () -> Offset) {
            fun move(p: Offset) {
                val t = now.wheel.at(p, expanded).takeIf { item(it)?.enabled == true }
                if (t == under) return
                under = t
                if (t != null) {
                    if (t.child == null) expanded = t.item.takeIf { now.items[it].children.isNotEmpty() }
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
            var done = false
            try {
                first?.let { move(corner() + it) }
                while (true) {
                    val c = awaitPointerEvent().changes.firstOrNull { it.id == finger } ?: break
                    c.consume()
                    move(corner() + c.position)
                    if (!c.pressed) {
                        done = true
                        break
                    }
                }
            } finally {
                if (done) choose(under) else close()
            }
        }

        if (open) {
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        slide(down.id, down.position) { Offset.Zero }
                    }
                }
            )
            Wheel(wheel, items, expanded, under, labels = unit > density * 0.8f, onChoose = ::choose)
        }

        // The middle of the button as it is drawn. It changes with every movement of the finger, so only
        // the placing may read it: read anywhere else, it would have the whole menu built again each time.
        val drawn = remember { mutableStateOf(home) }
        val speed = remember { mutableStateOf(Offset.Zero) }
        // Glides to its side when let go, with the speed of the finger; while dragged it is right under it.
        LaunchedEffect(home, dragging) {
            if (dragging) return@LaunchedEffect
            val from = speed.value
            speed.value = Offset.Zero
            animate(Offset.VectorConverter, drawn.value, home, from, spring(stiffness = 700f)) { p, _ -> if (!dragging) drawn.value = now.inside(p) }
        }
        Box(
            // This part stays where it is during a drag. A finger's place is measured from it, and if it
            // moved along, every movement would be measured from another point and the button would jump.
            Modifier.offset { (home - Offset(half, half)).round() }.size(BUTTON)
                .systemGestureExclusion() // sliding inwards from here must not be Android's Back
                .semantics(mergeDescendants = true) {
                    contentDescription = if (open) "Close the menu" else "Open the menu"
                    role = Role.Button
                    onClick { if (open) close() else open = true; true }
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        touches++
                        val corner = { now.home - Offset(now.half, now.half) }
                        var moved: Offset? = null
                        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                        pressed = true
                        try {
                            val early = withTimeoutOrNull(HOLD_MS) {
                                while (true) {
                                    val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                    c.consume()
                                    tracker.addPosition(c.uptimeMillis, c.position)
                                    if (!c.pressed) break
                                    if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                                        moved = c.position
                                        break
                                    }
                                }
                                true
                            } ?: false
                            when {
                                moved != null && !open -> {
                                    val from = drawn.value
                                    dragging = true
                                    fun follow(p: Offset) {
                                        drawn.value = now.inside(from + p - down.position)
                                    }
                                    try {
                                        follow(moved!!)
                                        while (true) {
                                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                            c.consume()
                                            tracker.addPosition(c.uptimeMillis, c.position)
                                            follow(c.position)
                                            if (!c.pressed) break
                                        }
                                    } finally {
                                        // A flick carries it on, so it goes where it was thrown.
                                        val v = tracker.calculateVelocity().let { Offset(it.x, it.y) }
                                        speed.value = v
                                        now.onPlace(ButtonPlace.near(drawn.value + v * FLICK_S, now.area, now.room))
                                        dragging = false
                                    }
                                }
                                early && moved == null -> if (open) close() else open = true
                                else -> {
                                    if (!open) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    open = true
                                    pressed = false
                                    slide(down.id, moved, corner)
                                }
                            }
                        } finally {
                            pressed = false
                        }
                    }
                },
        ) {
            Box(
                Modifier.offset { (drawn.value - home).round() }.size(BUTTON).testTag("floating button")
                    .graphicsLayer { this.alpha = alpha.value; scaleX = size.value; scaleY = size.value }
                    .clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) {
                val unread = items.sumOf { it.unread }
                BadgedBox({ if (unread > 0) Badge { LimitedText(LABEL_GROWTH) { Text(few(unread)) } } }) {
                    Icon(
                        painterResource(R.drawable.ic_session), contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp),
                    )
                }
            }
        }
    }
}

/** What a gesture needs of the newest layout while it goes on. */
private class Current(
    val area: Size, val half: Float, val room: Float, val home: Offset,
    val wheel: MenuWheel, val items: List<MenuItem>, val onPlace: (ButtonPlace) -> Unit,
) {
    /** [p] as the middle of the button, moved so that no part of it leaves the screen. */
    fun inside(p: Offset) = Offset(
        p.x.coerceIn(half, (area.width - half).coerceAtLeast(half)), p.y.coerceIn(half, (area.height - half).coerceAtLeast(half)),
    )
}

@Composable
private fun Wheel(wheel: MenuWheel, items: List<MenuItem>, expanded: Int?, under: Target?, labels: Boolean, onChoose: (Target) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val all = items.indices.map { Triple(Target(it), wheel.first[it], items[it]) } +
        (expanded?.let { e -> wheel.second(e).mapIndexed { i, s -> Triple(Target(e, i), s, items[e].children[i]) } }.orEmpty())

    fun lit(t: Target) = t == under || (t.child == null && t.item == expanded)
    Canvas(Modifier.fillMaxSize()) {
        val gap = 1.dp.toPx()
        for ((target, slice, item) in all) {
            val back = when {
                lit(target) && item.ends -> colors.error
                lit(target) -> colors.primary
                item.ends -> colors.errorContainer
                item.on -> colors.primaryContainer
                else -> colors.surfaceContainerHigh
            }
            drawPath(wheel.path(slice, gap), back)
        }
    }
    for ((target, slice, item) in all) {
        val tint = when {
            lit(target) && item.ends -> colors.onError
            lit(target) -> colors.onPrimary
            item.ends -> colors.onErrorContainer
            item.on -> colors.onPrimaryContainer
            else -> colors.onSurface
        }.copy(alpha = if (item.enabled) 1f else 0.38f)
        Column(
            Modifier.offset { (wheel.center(slice) - Offset(LABEL_WIDTH.toPx() / 2, LABEL_HEIGHT.toPx() / 2)).round() }
                .size(LABEL_WIDTH, LABEL_HEIGHT)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    if (!labels) contentDescription = item.label
                    if (item.on) selected = true
                    if (item.enabled) onClick { onChoose(target); true } else disabled()
                },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            BadgedBox({ if (item.unread > 0) Badge(Modifier.semantics { contentDescription = "New messages: ${item.unread}" }) { LimitedText(LABEL_GROWTH) { Text(few(item.unread)) } } }) {
                Icon(item.icon, contentDescription = null, tint = tint)
            }
            if (labels) LimitedText(LABEL_GROWTH) { Text(item.label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, softWrap = false, overflow = TextOverflow.Visible) }
        }
    }
}

/** The outline of a slice, with a narrow [gap] to the next one. */
private fun MenuWheel.path(s: Slice, gap: Float) = Path().apply {
    fun along(radius: Float, forward: Boolean) {
        val spare = gap / 2 / radius * 57.3f
        for (i in 0..STEPS) {
            val part = (if (forward) i else STEPS - i) / STEPS.toFloat()
            val p = point(s.from + spare + (s.sweep - 2 * spare) * part, radius)
            if (isEmpty) moveTo(p.x, p.y) else lineTo(p.x, p.y)
        }
    }
    along(s.inner + gap / 2, true)
    along(s.outer - gap / 2, false)
    close()
}

private fun Offset.round() = IntOffset(x.roundToInt(), y.roundToInt())

private val BUTTON = 56.dp
private val MARGIN = 8.dp
private val LABEL_WIDTH = 60.dp
private val LABEL_HEIGHT = 44.dp
private const val STEPS = 24
private const val HOLD_MS = 350L
/** The slices can't grow with the text, so neither can their labels. */
private const val LABEL_GROWTH = 1.1f
/** How long a flick goes on, in seconds. */
private const val FLICK_S = 0.15f
private const val IDLE_MS = 4_000L
