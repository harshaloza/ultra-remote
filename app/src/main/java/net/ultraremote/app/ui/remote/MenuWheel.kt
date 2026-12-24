package net.ultraremote.app.ui.remote

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Where the button rests: at the left or right side, and how far down (0 is the highest place, 1 the lowest). */
data class ButtonPlace(val right: Boolean, val down: Float) {
    /** @param room how much the middle of the button keeps free above and below it, for the wheel. */
    fun middle(area: Size, fromSide: Float, room: Float) = Offset(
        if (right) area.width - fromSide else fromSide,
        room + down * (area.height - 2 * room).coerceAtLeast(0f),
    )

    companion object {
        /** The nearest place to rest for a button let go with its middle at [at]. */
        fun near(at: Offset, area: Size, room: Float) = ButtonPlace(
            right = at.x > area.width / 2,
            down = ((at.y - room) / (area.height - 2 * room).coerceAtLeast(1f)).coerceIn(0f, 1f),
        )
    }
}

/** A piece of a ring. Angles are in degrees: -90 is straight up, 0 points into the screen, 90 is straight down. */
data class Slice(val from: Float, val sweep: Float, val inner: Float, val outer: Float) {
    val mid get() = from + sweep / 2
}

/** What the finger is on: a slice of the first ring, or [child] of it in the second. */
data class Target(val item: Int, val child: Int? = null)

/**
 * A half circle of choices around the button, opening into the screen. A choice may have a second ring.
 *
 * @param unit pixels per dp, already made smaller when the screen is low.
 */
class MenuWheel(val middle: Offset, private val right: Boolean, private val area: Size, private val unit: Float, private val children: List<Int>) {
    private val inner = INNER * unit
    private val edge = OUTER * unit
    private val outer = OUTER_SECOND * unit

    val first = children.indices.map { Slice(-90 + it * 180f / children.size, 180f / children.size, inner, edge) }

    /** The second ring of a choice: next to it, and turned as far as needed to stay on screen. */
    fun second(item: Int): List<Slice> {
        val n = children[item]
        if (n == 0) return emptyList()
        val highest = -degrees(asin((middle.y / outer).coerceIn(0f, 1f)))
        val lowest = degrees(asin(((area.height - middle.y) / outer).coerceIn(0f, 1f)))
        val sweep = minOf(CHILD_SWEEP, (lowest - highest) / n)
        val from = (first[item].mid - n * sweep / 2).coerceIn(highest, (lowest - n * sweep).coerceAtLeast(highest))
        return List(n) { Slice(from + it * sweep, sweep, edge, outer) }
    }

    fun point(angle: Float, radius: Float): Offset {
        val a = angle * PI.toFloat() / 180
        return middle + Offset(cos(a) * radius * if (right) -1 else 1, sin(a) * radius)
    }

    fun center(slice: Slice) = point(slice.mid, (slice.inner + slice.outer) / 2)

    /** @param opened the choice whose second ring is showing. */
    fun at(p: Offset, opened: Int?): Target? {
        val x = if (right) middle.x - p.x else p.x - middle.x
        val y = p.y - middle.y
        val radius = hypot(x, y)
        // A little behind the button still counts, because the finger may be at the screen's edge.
        val angle = degrees(atan2(y, x)).takeIf { it in -110f..110f }?.coerceIn(-89.9f, 89.9f) ?: return null
        if (radius < inner) return null
        if (opened != null && children[opened] > 0 && radius >= edge) {
            if (radius > outer + SPARE * unit) return null
            return second(opened).indexOfFirst { angle >= it.from && angle < it.from + it.sweep }.takeIf { it >= 0 }?.let { Target(opened, it) }
        }
        if (radius > edge + SPARE * unit) return null
        return Target(((angle + 90) / 180 * children.size).toInt())
    }

    private fun degrees(a: Float) = a * 180 / PI.toFloat()

    companion object {
        const val INNER = 60f
        const val OUTER = 156f
        const val OUTER_SECOND = 238f
        private const val CHILD_SWEEP = 18f
        private const val SPARE = 40f

        /** How large the wheel can be: 1 for its full size. */
        fun scale(height: Float, density: Float) = (height / (2 * (OUTER + 4) * density)).coerceIn(0.4f, 1f)
    }
}
